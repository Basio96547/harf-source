"""asr_final.nemo -> app/src/main/assets/ear.onnx: ضغط أكثر الأوزان إلى 4 بت وباقيها إلى 8، ثم تجهيز لمعالج v68، والرموز والمقاييس في الملف نفسه.

    python tools/ear/clips.py تسجيلات
    python tools/ear/make.py asr_final.nemo تسجيلات work

النموذج: huggingface.co/lemuralabs/lemura-arabic-asr-lite. و«تسجيلات» 800 ملف wav من clips.py: يُقرَّب عليها كل وزن (gptq.py)، ويُقاس بأربعة وعشرين منها مدى القيم، وبأربعة ميل المعالج (level.py).
يحتاج: numpy onnx onnxruntime onnxruntime-qnn soundfile pyyaml، ونحو 7 غيغابايت من الذاكرة ونصف ساعة على 4 أنوية.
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
import feats, gptq, level, nemo, net, quant, text_onnx  # noqa: E402

FRAMES = 1024
SECONDS = 10.2  # نافذة كاملة
CLIPS, RANGES = 800, 24
LEVELS = 1, 2, 5, 8


def feed(sound):
    """مدخلات الشبكة، وعدد خطوات الكلام فيها."""
    y = feats.features(sound)[:FRAMES]
    steps, away, keep = net.masks(len(y), FRAMES)
    whole = np.zeros((1, 1, FRAMES, feats.MELS), np.float32)
    whole[0, 0, :len(y)] = y
    return dict(features=whole, away=away.astype(np.float32), keep=keep.astype(np.float32)), steps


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

    files = sorted(pathlib.Path(sounds).glob("*.wav"), key=lambda file: (len(file.stem), file.stem))[:CLIPS]
    clips = [soundfile.read(file, dtype="float32") for file in files]
    assert len(clips) == CLIPS and all(rate == feats.RATE and sound.ndim == 1 for sound, rate in clips)
    feeds, steps = zip(*[feed(sound[:int(rate * SECONDS)]) for sound, rate in clips])
    fours = gptq.shrink(str(work / "float.onnx"), str(work / "four.onnx"), feeds, str(work / "probe.onnx"))
    scales = quant.quant(str(work / "four.onnx"), str(work / "small.onnx"), feeds[:RANGES], net.LAYERS, True, fours)

    ort.register_execution_provider_library(qnn.get_ep_name(), qnn.get_library_path())
    level.level(str(work / "small.onnx"), [{name: quant.put(value, scales[name]) for name, value in feeds[i].items()} for i in LEVELS], [steps[i] for i in LEVELS])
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
