"""يقرأ أوزان ملف .nemo إلى numpy بلا torch. لا ينفّذ الملف شيئًا: كل اسم خارج القائمة يوقف القراءة."""
import io, pickle, sys, tarfile, zipfile, collections
import numpy as np

KINDS = {"FloatStorage": np.float32, "HalfStorage": np.float16, "DoubleStorage": np.float64, "LongStorage": np.int64, "IntStorage": np.int32, "BoolStorage": np.bool_}


def _tensor(storage, offset, size, stride, *_):
    n = int(np.prod(size)) if size else 1
    if n == 0: return np.zeros(size, storage.dtype)
    width = storage.itemsize
    return np.lib.stride_tricks.as_strided(storage[offset:], size, [s * width for s in stride]).copy()


class Reader(pickle.Unpickler):
    def __init__(s, zipped, root):
        super().__init__(io.BytesIO(zipped.read(root + "data.pkl"))); s.zipped, s.root = zipped, root
    def find_class(s, module, name):
        if module == "torch" and name in KINDS: return KINDS[name]
        if (module, name) == ("torch._utils", "_rebuild_tensor_v2"): return _tensor
        if (module, name) == ("torch._utils", "_rebuild_parameter"): return lambda data, *_: data
        if (module, name) == ("collections", "OrderedDict"): return collections.OrderedDict
        raise pickle.UnpicklingError(f"غير مسموح: {module}.{name}")
    def persistent_load(s, pid):
        _, kind, key, _, _ = pid
        return np.frombuffer(s.zipped.read(f"{s.root}data/{key}"), kind)


def load(path):
    """(الأوزان، الإعداد نصًا، ملفات المفردات)"""
    with tarfile.open(path) as tar:
        files = {m.name.lstrip("./"): m for m in tar.getmembers() if m.isfile()}
        print({k: v.size for k, v in files.items()})
        read = lambda k: tar.extractfile(files[k]).read()
        blob = io.BytesIO(read(next(k for k in files if k.endswith("model_weights.ckpt"))))
        config = read(next(k for k in files if k.endswith("model_config.yaml"))).decode("utf-8")
        words = {k: read(k) for k in files if k.endswith(("vocab.txt", ".model", ".vocab"))}
    with zipfile.ZipFile(blob) as z:
        root = next(n for n in z.namelist() if n.endswith("data.pkl"))[:-len("data.pkl")]
        return dict(Reader(z, root).load()), config, words


if __name__ == "__main__":
    W, config, words = load(sys.argv[1])
    print(len(W), sum(v.size for v in W.values()) / 1e6, collections.Counter(str(v.dtype) for v in W.values())); print({k: len(v) for k, v in words.items()}); print(config[:6000])
