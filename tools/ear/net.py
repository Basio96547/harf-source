"""FastConformer-CTC بطول ثابت وعمليات يقبلها Hexagon v68. المدخل ملامح مطبّعة، والمخرج درجات الرموز لكل 80 جزءًا من الألف."""
import re
import numpy as np
import onnx
from onnx import helper as H, numpy_helper as N, TensorProto as TP

D, HEADS, LAYERS, FAR = 512, 8, 17, 25.0   # FAR: ما يُطرح من الموضع الفارغ قبل softmax


def from_onnx(path):
    """أوزان تصدير NeMo بأسماء النموذج الأصلي."""
    g = onnx.load(path).graph
    ini = {i.name: N.to_array(i) for i in g.initializer}
    W = {k: v for k, v in ini.items() if not k.startswith("onnx::")}
    for n in g.node:
        named = [i for i in n.input if i in ini and i.startswith("onnx::")]
        if not named or n.op_type not in ("MatMul", "Conv"): continue
        base = "encoder" + "." + n.name.strip("/").rsplit("/", 1)[0].replace("/", ".")
        base = base.replace("encoder.ctc_decoder", "ctc_decoder")
        if n.op_type == "MatMul": W[base + ".weight"] = ini[named[0]].T
        elif n.op_type == "Conv":
            W[base + ".weight"], W[base + ".bias"] = ini[named[0]], ini[named[1]]
    return W


def build(W, T, mask=True):
    t = T // 8
    nodes, inits, seen = [], [], {}

    def const(name, a):
        if name not in seen:
            seen[name] = 1; inits.append(N.from_array(np.ascontiguousarray(a), name))
        return name

    def op(kind, ins, name, **kw):
        out = f"{name}/{kind}"
        nodes.append(H.make_node(kind, ins, [out], name=out, **kw)); return out

    def f32(name, a): return const(name, np.asarray(a, np.float32))
    def i64(name, a): return const(name, np.asarray(a, np.int64))

    def conv(x, name, w, b=None, **kw):
        ins = [x, f32(name + ".weight", w)] + ([f32(name + ".bias", b)] if b is not None else [])
        return op("Conv", ins, name, **kw)

    def lin(x, name):           # Linear أو Conv1d بعرض 1، على الأقنية
        w = W[name + ".weight"].reshape(W[name + ".weight"].shape[0], -1)
        return conv(x, name, w[:, :, None, None], W.get(name + ".bias"))

    def norm(x, name):
        y = op("Transpose", [x], name + "/last", perm=[0, 2, 3, 1])
        y = op("LayerNormalization", [y, f32(name + ".weight", W[name + ".weight"]), f32(name + ".bias", W[name + ".bias"])], name, axis=-1, epsilon=1e-5)
        return op("Transpose", [y], name + "/back", perm=[0, 3, 1, 2])

    def swish(x, name): return op("Mul", [x, op("Sigmoid", [x], name)], name)

    def heads(x, name, last=False):     # [1,D,t,1] -> [1,H,t,D/H]
        y = op("Transpose", [x], name + "/last", perm=[0, 2, 3, 1])
        y = op("Reshape", [y, i64("to_heads", [1, t, HEADS, D // HEADS])], name + "/split")
        return op("Transpose", [y], name + "/heads", perm=[0, 2, 3, 1] if last else [0, 2, 1, 3])

    # مواضع نسبية ثابتة
    at = np.arange(t - 1, -t, -1, dtype=np.float32)[:, None]
    div = np.exp(np.arange(0, D, 2, dtype=np.float32) * -(np.log(10000.0) / D))
    pe = np.zeros((2 * t - 1, D), np.float32); pe[:, 0::2] = np.sin(at * div); pe[:, 1::2] = np.cos(at * div)

    def feed(x, name, normed):
        y = lin(norm(x, normed), name + ".linear1")
        y = lin(swish(y, name + "/act"), name + ".linear2")
        return op("Add", [x, op("Mul", [y, f32("half", 0.5)], name + "/half")], name)

    def attention(x, name):
        q = heads(lin(x, name + ".linear_q"), name + ".q")
        k = heads(lin(x, name + ".linear_k"), name + ".k", last=True)
        v = heads(lin(x, name + ".linear_v"), name + ".v")
        p = (pe @ W[name + ".linear_pos.weight"].T).reshape(2 * t - 1, HEADS, -1).transpose(1, 2, 0)[None]
        u, w = (W[f"{name}.pos_bias_{s}"][None, :, None, :] for s in "uv")
        near = op("MatMul", [op("Add", [q, f32(name + ".u", u)], name + "/u"), k], name + "/near")
        far = op("MatMul", [op("Add", [q, f32(name + ".v_", w)], name + "/v"), f32(name + ".p", p)], name + "/far")
        far = op("Pad", [far, i64("left", [0, 0, 0, 1, 0, 0, 0, 0]), f32("zero", 0)], name + "/far")
        far = op("Reshape", [far, i64("turn", [1, HEADS, 2 * t, t])], name + "/turn")
        far = op("Slice", [far, i64("one", [1]), i64("rows", [2 * t]), i64("two", [2])], name + "/turn")
        far = op("Reshape", [far, i64("unturn", [1, HEADS, t, 2 * t - 1])], name + "/unturn")
        far = op("Slice", [far, i64("nil", [0]), i64("cols", [t]), i64("three", [3])], name + "/unturn")
        s = op("Mul", [op("Add", [near, far], name + "/score"), f32("scale", (D // HEADS) ** -.5)], name + "/score")
        if mask: s = op("Add", [s, "away"], name + "/masked")
        y = op("MatMul", [op("Softmax", [s], name, axis=-1), v], name + "/mix")
        y = op("Reshape", [op("Transpose", [y], name + "/mix", perm=[0, 2, 1, 3]), i64("whole", [1, t, 1, D])], name + "/whole")
        return lin(op("Transpose", [y], name + "/back", perm=[0, 3, 1, 2]), name + ".linear_out")

    def convolve(x, name):
        a, b = f"{name}/glu_a", f"{name}/glu_b"
        nodes.append(H.make_node("Split", [lin(x, name + ".pointwise_conv1")], [a, b], name=name + "/glu", axis=1, num_outputs=2))
        y = op("Mul", [a, op("Sigmoid", [b], name + "/glu")], name + "/glu")
        if mask: y = op("Mul", [y, "keep"], name + "/keep")
        dw = W[name + ".depthwise_conv.weight"]; bias = W.get(name + ".depthwise_conv.bias")
        if name + ".batch_norm.weight" in W:        # يُدمج التطبيع في الالتفاف
            g = W[name + ".batch_norm.weight"] / np.sqrt(W[name + ".batch_norm.running_var"] + 1e-5)
            bias = ((bias if bias is not None else 0) - W[name + ".batch_norm.running_mean"]) * g + W[name + ".batch_norm.bias"]
            dw = dw * g[:, None, None]
        half = dw.shape[-1] // 2
        y = conv(y, name + ".depthwise", dw[:, :, :, None], bias, group=D, pads=[half, 0, half, 0])
        return lin(swish(y, name + "/act"), name + ".pointwise_conv2")

    x, c = "features", "encoder.pre_encode.conv."
    for i, kw in ((0, dict(strides=[2, 2], pads=[1] * 4)), (2, dict(strides=[2, 2], pads=[1] * 4, group=256)), (3, {}), (5, dict(strides=[2, 2], pads=[1] * 4, group=256)), (6, {})):
        x = conv(x, f"{c}{i}", W[f"{c}{i}.weight"], W[f"{c}{i}.bias"], **kw)
        if i in (0, 3, 6): x = op("Relu", [x], f"{c}{i}")
    out = "encoder.pre_encode.out"
    x = conv(x, out, W[out + ".weight"].reshape(D, 256, 1, -1), W[out + ".bias"])
    for i in range(LAYERS):
        n = f"encoder.layers.{i}"
        x = feed(x, n + ".feed_forward1", n + ".norm_feed_forward1")
        x = op("Add", [x, attention(norm(x, n + ".norm_self_att"), n + ".self_attn")], n + "/attended")
        x = op("Add", [x, convolve(norm(x, n + ".norm_conv"), n + ".conv")], n + "/convolved")
        x = norm(feed(x, n + ".feed_forward2", n + ".norm_feed_forward2"), n + ".norm_out")
    x = lin(x, "ctc_decoder.decoder_layers.0")
    nodes.append(H.make_node("Transpose", [x], ["logits"], name="logits", perm=[0, 2, 3, 1]))
    V = W["ctc_decoder.decoder_layers.0.bias"].shape[0]
    ins = [H.make_tensor_value_info("features", TP.FLOAT, [1, 1, T, 80])]
    if mask: ins += [H.make_tensor_value_info("away", TP.FLOAT, [1, 1, 1, t]), H.make_tensor_value_info("keep", TP.FLOAT, [1, 1, t, 1])]
    m = H.make_model(H.make_graph(nodes, "ear", ins, [H.make_tensor_value_info("logits", TP.FLOAT, [1, t, 1, V])], inits),
                     opset_imports=[H.make_opsetid("", 18)], ir_version=10)
    onnx.checker.check_model(m); return onnx.shape_inference.infer_shapes(m)


def masks(frames, T):
    """ما فيه صوت من مخرجات النافذة، ومنه القناعان."""
    n = min(-(-frames // 8), T // 8) if frames else 0
    keep = (np.arange(T // 8) < n).astype(np.float32)
    return n, (keep - 1)[None, None, None] * FAR, keep[None, None, :, None]
