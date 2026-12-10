"""Check the distant marker's depth and appearance in the 1280x720 Voxy replay."""

import re
import sys
from pathlib import Path

from PIL import Image, ImageStat

console = Path(sys.argv[1])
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
print(f"Verified {len(distances)} Voxy wall samples at {min(distances):.1f}–{max(distances):.1f} blocks and the color edit.")
