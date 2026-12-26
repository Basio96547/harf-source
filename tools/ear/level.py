"""معالج v68 يقرّب ناتج كل ضرب في اتجاه واحد، بمقدار ثابت لكل قناة أيًا كان الكلام، ويزيد مع أوزان 4 بت. يُقاس هنا على محاكيه ويُطرح مسبقًا."""
import collections
import pathlib
import re
import tempfile
import numpy as np, onnx, onnxruntime as ort
from onnx import helper as H, numpy_helper as N
import text_onnx


class Net:
    def __init__(self, path):
        self.path, self.model = path, onnx.load(path)
        self.values = {i.name: i for i in self.model.graph.initializer}
        made, read = {n.output[0]: n for n in self.model.graph.node}, collections.defaultdict(list)
        for n in self.model.graph.node:
            for name in n.input:
                read[name].append(n)
        self.parts = collections.defaultdict(list)  # طبقة طبقة، فتجهيزها معًا يطول كثيرًا
        for conv in self.model.graph.node:
            if conv.op_type == "Conv":
                (out,) = read[conv.output[0]]
                layer = re.search(r"layers\.(\d+)\.", conv.name)
                self.parts[int(layer[1]) if layer else -1].append((made[conv.input[0]], made[conv.input[1]], made[conv.input[2]], conv, out))

    def kind(self, node):
        return self.values[node.input[2]].data_type

    def real(self, feeds):
        """ما يدخل كل ضرب وما يخرج منه بالحساب الدقيق."""
        given = {i.name for i in self.model.graph.input}
        kinds = {name: self.kind(node) for part in self.parts.values() for first, _, _, _, out in part for name, node in ((first.input[0], first), (out.output[0], out))}
        wanted = [name for name in kinds if name not in given]
        light = onnx.load(self.path, load_external_data=False)
        light.graph.output.extend(H.make_tensor_value_info(name, kinds[name], None) for name in wanted)
        whole = pathlib.Path(self.path).with_name("whole.onnx")
        onnx.save(light, str(whole))
        session = ort.InferenceSession(str(whole), providers=["CPUExecutionProvider"])
        whole.unlink()
        return [{**feed, **dict(zip(wanted, session.run(wanted, feed)))} for feed in feeds]

    def errors(self, part, real, steps):
        """لكل ضرب: انحيازه، ومتوسط خطأ كل قناة بوحدات الخرج، والخطأ كله إلى الإشارة، وما ليس ثابتًا منه."""
        nodes, values, given, shown = {}, {}, {}, []
        for first, weight, bias, conv, out in self.parts[part]:
            # مدخل مستقل لكل ضرب، فلا يدخله خطأ ما قبله.
            first, conv, name = clone(first), clone(conv), first.input[0]
            first.input[0], first.output[0], conv.input[0] = name + "/in", name + "/real", name + "/real"
            given[name + "/in"] = name
            shown.append(out.output[0])
            for n in (first, weight, bias, conv, out):
                nodes[n.output[0]] = n
                values.update((i, self.values[i]) for i in n.input if i in self.values)
        info = lambda label, name: H.make_tensor_value_info(label, H.np_dtype_to_tensor_dtype(real[0][name].dtype), real[0][name].shape)
        model = H.make_model(H.make_graph(list(nodes.values()), "part", [info(*pair) for pair in given.items()], [info(name, name) for name in shown], list(values.values())), opset_imports=self.model.opset_import)
        model.ir_version = self.model.ir_version
        with tempfile.TemporaryDirectory() as folder:
            onnx.save(model, f"{folder}/part.onnx")
            session = text_onnx.npu(f"{folder}/part.onnx")
            ran = [session.run(shown, {label: one[name] for label, name in given.items()}) for one in real]
        for at, (_, _, bias, _, out) in enumerate(self.parts[part]):
            # ما بعد آخر الكلام صمت لا يُقرأ.
            cut = lambda a, n: a[:, :, :max(1, a.shape[2] * n // 128)].astype(np.float64)
            exact = [cut(one[out.output[0]], n) for one, n in zip(real, steps)]
            error = [cut(got[at], n) - e for got, n, e in zip(ran, steps, exact)]
            fixed = np.mean([e.mean((0, 2, 3)) for e in error], 0)
            loud = np.mean([e.std() for e in exact])
            size = lambda parts: float(np.sqrt(np.mean([(p ** 2).mean() for p in parts])) / loud)
            yield bias, out, fixed, size(error), size([e - fixed[None, :, None, None] for e in error])


def clone(node):
    copy = onnx.NodeProto()
    copy.CopyFrom(node)
    return copy


def level(path, feeds, steps):
    """يعدّل انحياز كل ضرب في الملف نفسه. [feeds] أعداد صحيحة كما تدخل الشبكة، و[steps] طول الكلام في كل منها."""
    net = Net(path)
    real, sizes = net.real(feeds), []
    for part in sorted(net.parts):
        for bias, out, fixed, whole, rest in net.errors(part, real, steps):
            value, scale = net.values[bias.input[0]], N.to_array(net.values[bias.input[1]])
            moved = N.to_array(value) - np.round(fixed * N.to_array(net.values[out.input[1]]) / scale)
            value.CopyFrom(N.from_array(moved.clip(-2 ** 31, 2 ** 31 - 1).astype(np.int32), value.name))
            sizes.append((whole, rest))
        print(part, "%.2f%% -> %.2f%%" % tuple(100 * np.mean(sizes, 0)), flush=True)
    data = pathlib.Path(path).name + ".data"
    pathlib.Path(path).with_name(data).unlink(missing_ok=True)
    onnx.save(net.model, path, save_as_external_data=True, location=data)
