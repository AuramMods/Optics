"""Check the namespaced material and resolved-projection hooks on the same test chart."""
from pathlib import Path
import sys

from PIL import Image, ImageStat

frames = Path(sys.argv[1]) / "minecraft/bliss-frames"


def rgb(name, x=578):
    with Image.open(frames / (name + ".png")) as image:
        return ImageStat.Stat(image.convert("RGB").crop((x, 327, x + 10, 345))).mean


def difference(a, b):
    return max(abs(x - y) for x, y in zip(a, b))


clear, near, far = map(rgb, ("material-clear", "material-near", "material-far"))
assert clear[2] > clear[1] + 50 and far[1] > near[1] + 45 and near[1] > clear[1] + 15
live, held = map(rgb, ("kind-live", "kind-held"))
assert live[1] > max(live[0], live[2]) + 30 and difference(live, held) < 4
assert difference(rgb("material-unknown"), rgb("material-off")) < 4
assert difference(rgb("material-far", 730), rgb("material-clear", 730)) < 4
print("Depth tint increased with hit distance. Fresh and held near-hit attribution agreed; unregistered ID and exterior stayed clear.")
