"""تسجيلات يُقاس عليها ضغط نموذج السماع: 160 بالفصحى من google/fleurs، و640 بلهجات من MASC. ورخصتهما CC BY 4.0.

    python tools/ear/clips.py تسجيلات

يقرأ نحو 3 غيغابايت من huggingface.co ولا يحفظ منها إلا 100 ميغابايت. لا يحتاج إلى مكتبات.
"""
import collections
import csv
import io
import itertools
import pathlib
import sys
import tarfile
import urllib.request
import zlib

FLEURS = "https://huggingface.co/datasets/google/fleurs/resolve/main/data/ar_eg/audio/dev.tar.gz"
MASC = "https://huggingface.co/datasets/pain/MASC/resolve/main/"
FORMAL, SPOKEN = 160, 640


def mixed(name):
    """ترتيب عشوائي ثابت: الاختيار نفسه في كل مرة."""
    return zlib.crc32(name.encode())


def spoken():
    """تسجيل من كل قناة، ثم ثانٍ من كل قناة، حتى تكتمل."""
    with urllib.request.urlopen(MASC + "transcript/dev/dev.csv") as page:
        rows = csv.DictReader(io.TextIOWrapper(page, "utf-8"), quoting=csv.QUOTE_NONE)
        videos = collections.defaultdict(list)
        for row in rows:
            if 1 <= float(row["duration"]) <= 10.2:
                videos[row["video_id"]].append(row["file_path"])
    turns = itertools.zip_longest(*(sorted(videos[video], key=mixed) for video in sorted(videos)))
    return [name for turn in turns for name in turn if name][:SPOKEN]


def take(url, names=None):
    """ملفات wav من أرشيف يُقرأ وهو يصل."""
    with urllib.request.urlopen(url) as page, tarfile.open(fileobj=page, mode="r|gz") as archive:
        for item in archive:
            name = pathlib.PurePosixPath(item.name).name
            if item.isfile() and name.endswith(".wav") and (names is None or name in names):
                yield name, archive.extractfile(item).read()


def main(folder):
    folder = pathlib.Path(folder)
    folder.mkdir(parents=True, exist_ok=True)
    formal = sorted(take(FLEURS), key=lambda pair: mixed(pair[0]))[:FORMAL]
    wanted = {name: place for place, name in enumerate(spoken())}
    found = {wanted[name]: sound for name, sound in take(MASC + "audio/dev/dev_01.tar.gz", wanted)}
    assert len(formal) == FORMAL and len(found) == SPOKEN, (len(formal), len(found))
    # أربعة من كل خمسة بلهجة، فأي جزء من القائمة خليط منهما.
    for i in range(FORMAL + SPOKEN):
        sound = formal[i // 5][1] if i % 5 == 0 else found[i - i // 5 - 1]
        (folder / f"{i}.wav").write_bytes(sound)


if __name__ == "__main__":
    main(*sys.argv[1:])
