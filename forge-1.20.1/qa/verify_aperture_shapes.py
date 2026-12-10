"""Verify the hole and GPU noise in the native-resolution aperture replay."""

import re
import sys
from pathlib import Path

from PIL import Image


console = Path(sys.argv[1])
frames = console.parent / "minecraft" / "bliss-frames"
log = console.read_text()
assert "Portal shape set to ring(outer=1,inner=0.53)." in log, "The ring command failed"
assert log.count("Portal edge set to wispy.") == 2, "The custom edge commands failed"


def mask_samples(before, after):
    _, start, phase = log.partition(f"QA_COMMAND {before} |")
    phase, finish, _ = phase.partition(f"QA_COMMAND capture {after} |")
    assert start and finish, f"Missing replay phase for {after}"
    samples = [(int(area), int(checksum), int(error)) for area, checksum, error in re.findall(
        r"Optics aperture probe candidates=1 covered=(\d+) hash=(-?\d+) gl=(\d+)", phase)]
    assert len(samples) >= 4, f"Too few GPU masks for {after}: {samples}"
    assert all(error == 0 for _, _, error in samples), f"OpenGL error during {after}: {samples}"
    return samples[-4:]


rectangle = mask_samples("server execute as @p at @s run optics edge plain", "shape-rectangle")
ring = mask_samples("server execute as @p at @s run optics shape aim ring(1,0.53)", "shape-ring")
frozen = mask_samples("server execute as @p at @s run optics edge wispy 0.36 0", "shape-frozen-edge")
animated = mask_samples("freeze-shader-time off", "shape-animated-edge")
assert 0.3 < ring[-1][0] / rectangle[-1][0] < 0.7, "The ring did not cut a substantial portion of the rectangular mask"
assert len({checksum for _, checksum, _ in ring}) == 1, "A plain ring changed with a fixed camera"
assert len({checksum for _, checksum, _ in frozen}) == 1, "A zero-speed edge still moved"
assert ring[-1][1] != frozen[-1][1], "The static wisp did not change the outline"
assert len({checksum for _, checksum, _ in animated}) >= 3, "The GPU mask did not animate"


def pixel(label, position):
    with Image.open(frames / f"shape-{label}.png") as image:
        assert image.size == (1280, 720), f"Unexpected replay size {image.size}"
        return image.convert("RGB").getpixel(position)


def distance(first, second):
    return sum(abs(a - b) for a, b in zip(first, second))


center = (642, 332)
rim = (788, 338)
assert distance(pixel("ring", center), pixel("baseline", center)) < distance(
    pixel("ring", center), pixel("rectangle", center)), "The screen still shows destination color inside the hole"
assert distance(pixel("ring", rim), pixel("rectangle", rim)) < distance(
    pixel("ring", rim), pixel("baseline", rim)), "The rim lost the destination color"
print(f"Verified the ring hole, {ring[-1][0]:,} covered pixels, and a configurable static or animated GPU edge.")
