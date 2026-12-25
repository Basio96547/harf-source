"""asr_final.nemo -> app/src/main/assets/ear.onnx: ضغط إلى 8 بت، ثم تجهيز لمعالج v68، والرموز والمقاييس في الملف نفسه.

    python tools/ear/make.py asr_final.nemo تسجيلات work

النموذج: huggingface.co/lemuralabs/lemura-arabic-asr-lite. و«تسجيلات» مجلد فيه 24 ملف wav عربيًا بمعدل 16000 (أُخذت من google/fleurs)، يُقاس بها مدى القيم.
يحتاج: numpy onnx onnxruntime onnxruntime-qnn soundfile pyyaml، ونحو 3 غيغابايت من الذاكرة ودقيقتين.
"""
import pathlib
import re
import sys

import numpy as np
import onnx
import onnxruntime as ort
import onnxruntime_qnn as qnn
import soundfile
import yaml

HERE = pathlib.Path(__file__).resolve().parent
sys.path[:0] = [str(HERE), str(HERE.parent)]
import feats, nemo, net, quant, text_onnx  # noqa: E402

FRAMES = 1024
SECONDS = (1.2, 2, 3, 5, 8, 10.2)  # من أمر قصير إلى نافذة كاملة


def feed(sound):
    y = feats.features(sound)[:FRAMES]
    steps, away, keep = net.masks(len(y), FRAMES)
    whole = np.zeros((1, 1, FRAMES, feats.MELS), np.float32)
    whole[0, 0, :len(y)] = y
    return dict(features=whole, away=away.astype(np.float32), keep=keep.astype(np.float32))


def main(source, sounds, work):
    work = pathlib.Path(work).resolve()
    work.mkdir(parents=True, exist_ok=True)
    weights, config, _ = nemo.load(source)
    config = yaml.safe_load(config)
    weights = {re.sub("^decoder[.]", "ctc_decoder.", name): value for name, value in weights.items()}
    assert config["encoder"]["xscaling"]  # مخرج التقليل يُضرب في جذر العرض
    for name in ("weight", "bias"):
        weights[f"encoder.pre_encode.out.{name}"] = weights[f"encoder.pre_encode.out.{name}"] * np.float32(net.D ** .5)
    onnx.save(net.build(weights, FRAMES), str(work / "float.onnx"))

    files = sorted(pathlib.Path(sounds).glob("*.wav"), key=lambda file: (len(file.stem), file.stem))[:24]
    clips = [soundfile.read(file, dtype="float32") for file in files]
    assert len(clips) == 24 and all(rate == feats.RATE and sound.ndim == 1 for sound, rate in clips)
    feeds = [feed(sound[:int(rate * SECONDS[i % len(SECONDS)])]) for i, (sound, rate) in enumerate(clips)]
    scales = quant.quant(str(work / "float.onnx"), str(work / "small.onnx"), feeds, net.LAYERS, True)

    ort.register_execution_provider_library(qnn.get_ep_name(), qnn.get_library_path())
    ready = work / "ready.onnx"
    ready.unlink(missing_ok=True)
    text_onnx.npu(str(work / "small.onnx"), **{"ep.context_enable": "1", "ep.context_embed_mode": "0", "ep.context_file_path": str(ready)})
    model = onnx.load(str(ready), load_external_data=False)
    (node,) = model.graph.node  # جزء واحد كله على المعالج
    about = {item.name: item for item in node.attribute}
    # يُقرأ من ذاكرة التطبيق لا من ملف مستقل، فلا يُخزَّن في الجوال مرتين.
    about["ep_cache_context"].s = (work / about["ep_cache_context"].s.decode()).read_bytes()
    about["embed_mode"].i = 1
    del model.metadata_props[:]
    pieces = config["decoder"]["vocabulary"]
    assert not any("\n" in piece for piece in pieces)
    for key, value in dict(pieces="\n".join(pieces), features="%r,%d" % tuple(scales["features"]), logits=repr(scales["logits"][0])).items():
        item = model.metadata_props.add()
        item.key, item.value = key, value
    target = HERE.parents[1] / "app/src/main/assets/ear.onnx"
    target.write_bytes(model.SerializeToString())
    print(target, target.stat().st_size, scales)


if __name__ == "__main__":
    main(*sys.argv[1:])
