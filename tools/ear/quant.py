"""شبكة عائمة -> أوزان 8 بت وتنشيط 16 بت كما يقبل v68. مدخلات الضرب الثانية (k وv) 8 بت، لأن الجيل 68 لا يضرب 16 في 16."""
import sys, os, collections, numpy as np, onnx
from onnx import numpy_helper as N, TensorProto as TP
from onnxruntime.quantization import QuantType, quantize, CalibrationDataReader, CalibrationMethod
from onnxruntime.quantization.execution_providers.qnn import get_qnn_qdq_config


class Feed(CalibrationDataReader):
    def __init__(s, items): s.items, s.i = items, 0
    def get_next(s):
        s.i += 1
        return s.items[s.i - 1] if s.i <= len(s.items) else None
    def rewind(s): s.i = 0


def quant(src, out, feeds, layers, big=False, fours={}):
    """[fours]: مقاييس الأوزان التي قُرّبت إلى 4 بت (gptq.py)، وما سواها 8 بت."""
    # مكتبة أندرويد لا تصنع مدخلًا من 16 بت بلا إشارة، فالمدخلات بايتات تُحوَّل داخل الشبكة.
    small = {name: [{"quant_type": QuantType.QUInt8}] for name in ("features", "away", "keep")}
    for i in range(layers):
        n = f"encoder.layers.{i}.self_attn"
        for t in (f"{n}.k/heads/Transpose", f"{n}.v/heads/Transpose"): small[t] = [{"quant_type": QuantType.QUInt8}]
    for n in onnx.load(src, load_external_data=False).graph.node:        # v68 يرفض تطبيعًا أوزانه int8
        if n.op_type == "LayerNormalization": small[n.input[1]] = [{"quant_type": QuantType.QUInt8}]
    for name, scale in fours.items():
        small[name] = [{"quant_type": QuantType.QInt4, "axis": 0, "scale": s, "zero_point": np.int8(0)} for s in scale]
    cfg = get_qnn_qdq_config(src, Feed(feeds), activation_type=QuantType.QUInt16, weight_type=QuantType.QInt8, per_channel=True,
                             calibrate_method=CalibrationMethod.MinMax, init_overrides=small)
    cfg.use_external_data_format = big
    quantize(src, out, cfg)
    m = onnx.load(out, load_external_data=False)
    print(os.path.getsize(out) // 1024, "KB", dict(collections.Counter(n.op_type for n in m.graph.node)))
    return whole(m, out)


def whole(m, out):
    """يحذف التحويل من الكسور وإليها عند الطرفين، فلا يبقى في الشبكة كسر، ويعيد (المقياس، الصفر) لكل طرف."""
    g = m.graph; ini = {i.name: i for i in g.initializer}; scales = {}
    def of(n): return float(N.to_array(ini[n.input[1]])), int(N.to_array(ini[n.input[2]]))
    def swap(old, new):
        for n in g.node:
            for names in (n.input, n.output):
                for k, x in enumerate(names):
                    if x == old: names[k] = new
    for i in g.input:
        (q,) = [n for n in g.node if n.op_type == "QuantizeLinear" and n.input[0] == i.name]
        scales[i.name] = of(q); g.node.remove(q); swap(q.output[0], i.name); i.type.tensor_type.elem_type = ini[q.input[2]].data_type
    for o in g.output:
        (d,) = [n for n in g.node if o.name in n.output]; assert d.op_type == "DequantizeLinear"
        scales[o.name] = of(d); g.node.remove(d); swap(d.input[0], o.name); o.type.tensor_type.elem_type = ini[d.input[2]].data_type
    del g.value_info[:]; onnx.save(m, out)
    print({k: v for k, v in scales.items()}, {v.name: TP.DataType.Name(v.type.tensor_type.elem_type) for v in [*g.input, *g.output]})
    return scales


def put(x, scale): return np.clip(np.round(x / scale[0]) + scale[1], 0, 255).astype(np.uint8)
