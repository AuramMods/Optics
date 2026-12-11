"""Compare the same 1x wall on the direct and forced cropped G-buffer paths."""
import re
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageStat


def read(work, expected):
    log = (work / "console.log").read_text()
    samples = re.findall(r"coverage=([\d.]+) density=1.0 captured=" + expected + r" passed=([1-9]\d*)", log)
    assert samples and "QA_COMMAND_ERROR" not in log
    assert "visible=0 focused=0 gl=0" in log
    with Image.open(work / "minecraft/bliss-frames/parity-wall.png") as image:
        return samples[-1][0], image.convert("RGB").crop((565, 300, 715, 420))


if sys.argv[1:] == ["--scene"]:
    base = Path(__file__).with_name("portal-capture.txt").read_text().split("capture crop-native")[0]
    print(base.replace("hide-hud", "hide-hud\nfreeze-shader-time 0") + "capture parity-wall\nsnapshot")
    sys.exit(0)

direct_area, direct = read(Path(sys.argv[1]), "false")
cropped_area, cropped = read(Path(sys.argv[2]), "true")
assert direct_area == cropped_area
assert min(ImageStat.Stat(direct).stddev) > 8, "Missing colored wall reference"
error = ImageStat.Stat(ImageChops.difference(direct, cropped)).mean
assert max(error) < 3, error
print(f"At {float(direct_area):.3%} coverage, 1x direct/cropped mean absolute RGB differences are {error}.")
