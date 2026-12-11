"""Exercise an SSR miss and hit against a red/white parent wall at a fixed camera position."""
from pathlib import Path
import sys

from PIL import Image, ImageChops, ImageStat

frames = Path(sys.argv[1]) / "minecraft/bliss-frames"
images = {}
for name in ("clear", "miss", "hit", "rough", "fresnel", "off"):
    with Image.open(frames / f"coat-{name}.png") as image:
        images[name] = image.convert("RGB")


def delta(a, b, rect):
    return max(ImageStat.Stat(ImageChops.difference(images[a].crop(rect), images[b].crop(rect))).mean)


r, g, b = images["miss"].getpixel((640, 360))
assert g > max(r, b) + 40
r, g, b = images["hit"].getpixel((640, 360))
assert r > max(g, b) + 50
inside = (596, 335, 652, 385)
assert delta("rough", "hit", inside) > 6
assert delta("fresnel", "off", inside) < 6
assert delta("off", "hit", inside) > 25
assert delta("clear", "miss", (700, 330, 745, 380)) < 5
print("Verified an SSR wall hit, miss color, roughness, Fresnel and uncoated parent pixels.")
