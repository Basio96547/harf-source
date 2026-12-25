"""يجهّز نموذجي الكلام لمعالج الذكاء في Snapdragon 888 كما يُجهَّز habit.onnx: QAIRT 2.47.0، والناتج عقدة واحدة فيها كل الشبكة.

التشغيل على لينكس x86_64:
    pip install onnx onnxruntime==1.26.0 onnxruntime-qnn==2.3.0 && python text_onnx.py SOURCE_FOLDER OUTPUT_FOLDER
"""
import collections
import json
import pathlib
import sys
import tempfile

import numpy as np
import onnx
import onnxruntime as ort
import onnxruntime_qnn as qnn
from onnx import helper


def npu(source, **config):
    """جلسة على محاكي الجيل v68، وتفشل إن احتاج أي جزء إلى المعالج العادي."""
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    for key, value in {"session.disable_cpu_ep_fallback": "1", **config}.items():
        options.add_session_config_entry(key, value)
    devices = [device for device in ort.get_ep_devices() if device.ep_name == qnn.get_ep_name()]
    options.add_provider_for_devices(devices, {"backend_path": qnn.get_qnn_htp_path(), "htp_arch": "68", "soc_model": "30", "offload_graph_io_quantization": "0"})
    return ort.InferenceSession(source, options)


def compiled(source, name):
    with tempfile.TemporaryDirectory() as folder:
        path = f"{folder}/ready.onnx"
        npu(source, **{"ep.context_enable": "1", "ep.context_embed_mode": "1", "ep.context_file_path": path})
        ready = onnx.load(path)
    print(name, "nodes after preparation:", dict(collections.Counter(f"{n.domain or 'ai.onnx'}:{n.op_type}" for n in ready.graph.node)), "leftover weights:", len(ready.graph.initializer))
    graph = helper.make_graph(ready.graph.node, name, ready.graph.input, ready.graph.output)
    made = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 21), helper.make_opsetid("com.microsoft", 1)], ir_version=10)
    onnx.checker.check_model(made)
    return made


if __name__ == "__main__":
    source, out = map(pathlib.Path, sys.argv[1:3])
    ort.register_execution_provider_library(qnn.get_ep_name(), qnn.get_library_path())
    for name in ("commands", "importance"):
        plain = str(source / f"{name}_u8.onnx")
        made = compiled(plain, name)
        (node,) = made.graph.node                         # أكثر من عقدة تعني أن جزءًا بقي خارج معالج الذكاء
        assert node.op_type == "EPContext" and not made.graph.initializer
        asset = out / f"{name}.onnx"
        asset.write_bytes(made.SerializeToString())
        print(name, asset.stat().st_size, "bytes", {a.name: a.i or (a.s[:40] if a.name != "ep_cache_context" else f"{len(a.s)} bytes") for a in node.attribute})
