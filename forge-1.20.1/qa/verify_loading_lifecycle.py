"""Check destination identity through FOV, resize, reload, replacement and removal."""

import csv
import re
import sys
from pathlib import Path

from PIL import Image, ImageStat


def verify(work):
    log = (work / "console.log").read_text()
    states = re.findall(r"^QA_STATE .*", log, re.MULTILINE)
    assert len(states) == 3 and all("visible=0 focused=0 gl=0" in state for state in states)
    pipelines = [re.search(r"pipeline=(\d+)", state)[1] for state in states]
    assert pipelines[0] != pipelines[1] == pipelines[2], pipelines
    sizes = {}
    for name in ("first", "lens", "resized", "reloaded", "replaced", "returned", "removed"):
        with Image.open(work / "minecraft" / "bliss-frames" / f"{name}.png") as image:
            sizes[name] = image.size
            center_x, center_y = image.width // 2, image.height // 2
            region = (center_x - 12, center_y - 12, center_x + 12, center_y + 12)
            color = ImageStat.Stat(image.convert("RGB").crop(region)).mean
        red, green, blue = color
        if name in ("replaced", "returned"):
            assert green > max(red, blue) + 30, (name, color)
        elif name == "removed":
            assert blue > green > red, (name, color)
        else:
            assert min(red, blue) > green + 40, (name, color)
    assert sizes["first"] == sizes["lens"] != sizes["resized"] == sizes["reloaded"], sizes
    with (work / 'minecraft/portal-load.csv').open() as stream:
        trace = list(csv.DictReader(stream))
    reused = sum(int(row['reusedMeshes']) for row in trace)
    retained = max(int(row['retainedBytes']) for row in trace)
    assert reused > 0 and 0 < retained <= 32 << 20, (reused, retained)
    assert all(int(trace[-1][key]) == 0 for key in ('demand', 'sections', 'retainedBytes', 'dirty', 'building'))
    print("Verified magenta through lens, resize and reload, then lime on replacement and return, then sky.")
    print(f"Reused {reused} meshes. Retained bytes peaked at {retained} and returned to zero.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
