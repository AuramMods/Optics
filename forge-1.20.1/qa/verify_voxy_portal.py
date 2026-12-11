"""Check the distant marker's depth and appearance in the 1280x720 Voxy replay."""

import argparse
import re
from pathlib import Path

from PIL import Image, ImageStat

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("console", type=Path)
parser.add_argument("--captured", action="store_true", help="Require wall samples from the reduced-size Voxy target")
args = parser.parse_args()
console = args.console
log = console.read_text()
frames = console.parent / "minecraft" / "bliss-frames"


def green_bias(label):
    with Image.open(frames / f"{label}.png") as frame:
        if frame.size != (1280, 720):
            raise ValueError("Run the Voxy portal replay at 1280x720")
        red, green, blue = ImageStat.Stat(frame.convert("RGB").crop((602, 330, 620, 370))).mean
        return green - (red + blue) / 2


original = green_bias("ridge-through-portal")
edited = green_bias("edited-ridge-through-portal")
direct = green_bias("ridge-direct")
if abs(original) < 8 or edited * original >= 0 or abs(edited) < 8 or edited * direct <= 0:
    raise AssertionError(f"The marker did not change hue through the portal and match the direct view: {original}, {edited}, {direct}")

samples = re.findall(r"Optics Voxy portal probe minecraft:overworld distance=([\d.]+) gl=(\d+)", log)
distances = [float(distance) for distance, error in samples if error == "0" and 128 < float(distance) < 140]
if not distances or any(error != "0" for _, error in samples):
    raise AssertionError(f"Expected clean samples of the wall at about 132 blocks, saw {samples}")
if args.captured:
    captured = re.findall(r"Optics Voxy portal probe minecraft:overworld distance=([\d.]+) gl=0 listBuilds=\d+ captured=(\d+)x(\d+)", log)
    if not any(128 < float(d) < 140 and 0 < int(w) < 640 and 0 < int(h) < 360 for d, w, h in captured):
        raise AssertionError(f"No reduced-size Voxy capture resolved the wall depth: {captured}")
print(f"Verified {len(distances)} Voxy wall samples at {min(distances):.1f}–{max(distances):.1f} blocks and the color edit.")
