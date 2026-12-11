"""Check that the destination bearing moves on screen while its mesh stays resident."""

import re
import sys
from itertools import combinations
from pathlib import Path

from PIL import Image


console = Path(sys.argv[1])
frames = console.parent / "minecraft" / "bliss-frames"
log = console.read_text()
assert re.search(r"^\[[\d:]+\] \[Server thread/INFO\].*\] OPTICS_BEARING_ARM_ASSEMBLED$", log, re.M), (
    "Create did not assemble the wool arm"
)

moving = log.partition("QA_COMMAND capture bearing-moving-a |")[2]
steady, _, removed = moving.partition("QA_COMMAND server setblock 224 83 13 minecraft:air |")
pattern = r"Optics Create contraption probe entity=([\da-f-]+).*rotation=\(([^)]+)\).*? uploads=(\d+)"
poses = re.findall(pattern, steady)
assert len({entity for entity, _, _ in poses}) == 1, f"Expected one rotating entity: {poses}"
assert len({rotation for _, rotation, _ in poses}) >= 2, f"Expected different rotations: {poses}"
uploads = {count for _, _, count in poses}
uploads.update(re.findall(r"Optics terrain probe draws=\d+ [^\n]*? uploads=(\d+)", steady))
assert len(uploads) == 1, f"Geometry uploads changed while turning: {uploads}"
assert "QA_COMMAND capture bearing-removed |" in removed, "Missing the disassembly capture"
assert "Optics Create contraption probe" not in removed.split("QA_COMMAND capture bearing-removed |")[1], (
    "The removed bearing is still drawing"
)


def red_wool(label):
    with Image.open(frames / f"bearing-{label}.png") as image:
        assert image.size == (1280, 720), f"Unexpected replay size {image.size}"
        region = image.convert("RGB").crop((385, 122, 836, 442))
        return {index for index, (r, g, b) in enumerate(region.getdata()) if r >= 12 and r > 1.5 * max(g, b)}


arms = [red_wool(f"moving-{label}") for label in "abc"]
assert all(len(arm) > 100 for arm in arms), "The red wool tip is missing from a powered frame"
changes = [len(first ^ second) for first, second in combinations(arms, 2)]
assert min(changes) > 500, f"Expected three distinct red wool positions through the portal: {changes}"
print(f"Verified three moving Create poses, {changes} changed red wool pixels and stable geometry uploads.")
