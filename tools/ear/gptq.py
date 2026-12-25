"""أوزان 4 بت: كل عمود يُقرَّب، ثم يعوّض ما بعده خطأه (GPTQ، Frantar 2022)، بمدخلات الطبقات من كلام حقيقي. حساب واحد بلا تدريب."""
import re
import numpy as np, onnx, onnxruntime as ort
from onnx import helper as H, numpy_helper as N, TensorProto as TP

# ما قبل الطبقات وما بعدها 8 بت: صغير، ومنه يدخل الصوت وتخرج الحروف.
BIG = re.compile(r"layers\.(\d+)\.(feed_forward\d\.linear\d|self_attn\.linear_\w+|conv\.pointwise_conv\d)\.weight$")
# وهذه تبقى 8 بت: قيس كل جزء وحده بأربعة، فهي خُمس الحجم وأكثر من ثلثي الضرر.
KEEP = {
    "conv": (7, 9, 10, 11, 12, 13, 14, 15),
    "self_attn": (11, 12, 14, 15, 16),
    "feed_forward1.linear1": (7, 8, 11, 13, 15),
    "feed_forward2.linear1": (12, 13, 15),
    "feed_forward2.linear2": (12, 14),
}


def coarse(name):
    """هل يُكتب هذا الوزن بأربعة بت؟"""
    found = BIG.search(name)
    return bool(found) and not any(found[2].startswith(part) and int(found[1]) in layers for part, layers in KEEP.items())


def hessians(source, feeds, probe):
    """لكل وزن: مدخلاته × منقولها، على ما فيه صوت فقط."""
    m = onnx.load(source)
    names = {n.input[1]: n.input[0] for n in m.graph.node if n.op_type == "Conv" and coarse(n.input[1])}
    wanted = sorted(set(names.values()))
    m.graph.output.extend(H.make_tensor_value_info(x, TP.FLOAT, None) for x in wanted)
    onnx.save(m, probe)
    session, total = ort.InferenceSession(probe, providers=["CPUExecutionProvider"]), {}
    for start in range(0, len(feeds), 12):
        parts = {x: [] for x in wanted}
        for feed in feeds[start:start + 12]:
            n = int(feed["keep"].sum())
            for x, a in zip(wanted, session.run(wanted, feed)):
                parts[x].append(a[0, :, :n, 0])
        for x in wanted:  # الجمع دفعة واحدة أسرع بكثير من جمع كل تسجيل وحده
            a = np.concatenate(parts.pop(x), 1)
            total[x] = total.get(x, 0) + a @ a.T
    return {w: total[x] for w, x in names.items()}


def solve(w, h, damp=.01, block=128):
    """w: [خرج، دخل] -> (أعداد من ‎-8‎ إلى 7، مقياس لكل خرج)."""
    w, h = w.astype(np.float64), h.astype(np.float64)
    dead = np.diag(h) == 0
    h[dead, dead] = 1
    w[:, dead] = 0
    # قص الأطراف أنفع من توسيع المقياس لأجلها، والأعمدة الأعلى صوتًا أهم.
    weigh, top, best, s = np.diag(h).copy(), np.abs(w).max(1), np.full(len(w), np.inf), np.ones(len(w))
    for part in np.linspace(.4, 1.05, 27):
        c = np.maximum(top * part / 7, 1e-12)
        e = ((np.clip(np.round(w / c[:, None]), -8, 7) * c[:, None] - w) ** 2 * weigh).sum(1)
        k = e < best
        best[k], s[k] = e[k], c[k]
    order = np.argsort(-weigh)
    w, h, d = w[:, order], h[order][:, order], len(h)
    h[np.diag_indices(d)] += damp * weigh.mean()
    u, q = np.linalg.cholesky(np.linalg.inv(h)).T, np.zeros_like(w)
    for a in range(0, d, block):
        b = min(a + block, d)
        errors = np.zeros((len(w), b - a))
        for i in range(a, b):
            q[:, i] = np.clip(np.round(w[:, i] / s), -8, 7)
            e = errors[:, i - a] = (w[:, i] - q[:, i] * s) / u[i, i]
            w[:, i:b] -= np.outer(e, u[i, i:b])
        w[:, b:] -= errors @ u[a:b, b:]
    back = np.empty_like(q)
    back[:, order] = q
    return back, s.astype(np.float32)


def shrink(source, out, feeds, probe):
    """يكتب الشبكة نفسها بأوزان مقرّبة، ويعيد مقياس كل وزن ليحفظه التكميم كما هو."""
    h, m, scales = hessians(source, feeds, probe), onnx.load(source), {}
    for i in m.graph.initializer:
        if i.name in h:
            w = N.to_array(i)
            q, s = solve(w.reshape(len(w), -1), h.pop(i.name))
            i.CopyFrom(N.from_array((q * s[:, None]).reshape(w.shape).astype(np.float32), i.name))
            scales[i.name] = s
    onnx.save(m, out)
    return scales
