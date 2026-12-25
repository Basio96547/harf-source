"""يصنع app/src/main/assets/habit.onnx: شبكة «التطبيق التالي» مجهّزة سلفًا لمعالج الذكاء في Snapdragon 888.

الأوزان مُدخل لا جزء من الملف، فما يتعلمه الجوال يتغير والملف ثابت، ولا يُحمل مُجهِّز الشبكات (34 م.ب) داخل التطبيق.
التشغيل على لينكس x86_64، والنسخة 2.3.0 تحمل QAIRT 2.47.0، فيجب أن تطابقها نسخة qnn-runtime في build.gradle.kts:
    pip install onnx onnxruntime==1.26.0 onnxruntime-qnn==2.3.0 && python tools/habit_onnx.py
"""
import pathlib
import tempfile

import numpy as np
import onnx
import onnxruntime as ort
import onnxruntime_qnn as qnn
from onnx import TensorProto as T, helper, numpy_helper

APPS, INPUTS = 128, 3 * 128 + 24 + 7 + 2  # كما في HabitNet.kt
ASSET = pathlib.Path(__file__).parents[1] / "app/src/main/assets/habit.onnx"


def network():
    """scores = context × weights، كلها أعداد صحيحة لأن الجيل v68 بلا كسور عشرية."""
    scales = {"x8": (1 / 255, 0, np.uint8), "x16": (1 / 65535, 0, np.uint16), "w": (1 / 127, 128, np.uint8), "y": (12 / 65535, 32768, np.uint16)}
    constants = [numpy_helper.from_array(np.array(value, kind), f"{name}_{part}")
                 for name, (scale, zero, kind) in scales.items() for part, value, kind in (("scale", scale, np.float32), ("zero", zero, kind))]
    node = lambda op, source, name, out: helper.make_node(op, [source, f"{name}_scale", f"{name}_zero"], [out])
    graph = helper.make_graph(
        [
            node("DequantizeLinear", "context", "x8", "context_f"),
            node("QuantizeLinear", "context_f", "x16", "context_16"),
            node("DequantizeLinear", "context_16", "x16", "x"),
            node("DequantizeLinear", "weights", "w", "w"),
            helper.make_node("MatMul", ["x", "w"], ["y"]),
            node("QuantizeLinear", "y", "y", "scores"),
        ],
        "habit",
        [helper.make_tensor_value_info("context", T.UINT8, [1, INPUTS]), helper.make_tensor_value_info("weights", T.UINT8, [INPUTS, APPS])],
        [helper.make_tensor_value_info("scores", T.UINT16, [1, APPS])],
        constants,
    )
    return model(graph)


def model(graph, *domains):
    made = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 21), *domains], ir_version=10)
    onnx.checker.check_model(made)
    return made


def npu(source, **config):
    """جلسة على محاكي الجيل v68، وتفشل إن احتاج أي جزء إلى المعالج العادي."""
    options = ort.SessionOptions()
    for key, value in {"session.disable_cpu_ep_fallback": "1", **config}.items():
        options.add_session_config_entry(key, value)
    devices = [device for device in ort.get_ep_devices() if device.ep_name == qnn.get_ep_name()]
    options.add_provider_for_devices(devices, {"backend_path": qnn.get_qnn_htp_path(), "htp_arch": "68", "soc_model": "30", "offload_graph_io_quantization": "0"})
    return ort.InferenceSession(source, options)


def compiled(source):
    with tempfile.TemporaryDirectory() as folder:
        path = f"{folder}/ready.onnx"
        npu(source, **{"ep.context_enable": "1", "ep.context_embed_mode": "1", "ep.context_file_path": path})
        ready = onnx.load(path)
    return model(helper.make_graph(ready.graph.node, "habit", ready.graph.input, ready.graph.output), helper.make_opsetid("com.microsoft", 1))


if __name__ == "__main__":
    ort.register_execution_provider_library(qnn.get_ep_name(), qnn.get_library_path())
    source = network().SerializeToString()
    ASSET.write_bytes(compiled(source).SerializeToString())
    phone, reference = npu(str(ASSET)), ort.InferenceSession(source, providers=["CPUExecutionProvider"])
    random, worst = np.random.default_rng(0), 0
    for _ in range(200):
        feed = {"context": random.integers(0, 256, (1, INPUTS), np.uint8) * (random.random((1, INPUTS)) < .03),
                "weights": random.integers(1, 256, (INPUTS, APPS), np.uint8)}
        worst = max(worst, np.abs(phone.run(None, feed)[0].astype(int) - reference.run(None, feed)[0].astype(int)).max())
    print(f"{ASSET.name}: {ASSET.stat().st_size} bytes, worst difference from the reference {worst} of 65535")
