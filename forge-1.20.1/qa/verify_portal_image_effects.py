"""Verify destination color, edge softness, displacement, and home pixels on the matched replay."""
from pathlib import Path
import sys

from PIL import Image, ImageChops, ImageStat

work = Path(sys.argv[1])
frames = work / "minecraft/bliss-frames"


def frame(label):
    with Image.open(frames / f"fx-{label}.png") as image:
        return image.convert("RGB")


def difference(first, second, box):
    return ImageStat.Stat(ImageChops.difference(first.crop(box), second.crop(box))).mean


clear = frame("clear")
inside = (590, 315, 675, 405)
outside = (695, 315, 760, 405)
for name in ("haze", "warp", "blur"):
    effect = frame(name)
    home = difference(clear, effect, outside)
    change = difference(clear, effect, inside)
    assert max(home) < 4, (name, home)
    assert max(change) > {"blur": 5, "warp": 12, "haze": 50}[name], (name, change)
    if name == "haze":
        red, green, blue = effect.getpixel((605, 360))
        assert green > 2 * max(red, blue), (red, green, blue)
    if name == "blur":
        # On the yellow side of the magenta/yellow boundary, blue spreads inward.
        band = (620, 330, 623, 390)
        assert ImageStat.Stat(effect.crop(band)).mean[2] > ImageStat.Stat(clear.crop(band)).mean[2] + 8
    print(name, "destination RGB mean difference", change, "home", home)
