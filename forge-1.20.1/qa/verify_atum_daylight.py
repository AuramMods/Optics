"""Compare matched 960 × 540 Atum mirror and virtual-camera captures from atum-daylight-mirror.txt."""
import sys
from pathlib import Path
from statistics import median

from PIL import Image, ImageOps, ImageStat


def load(frames, time, view):
    with Image.open(frames / f"{time}-{view}.png") as source:
        assert source.size == (960, 540)
        image = source.convert("RGB")
    return ImageOps.mirror(image) if view == "reflected" else image


def sample(image, box, emitter_channel=None):
    patch = image.crop(box)
    if emitter_channel is None:
        return tuple(ImageStat.Stat(patch).median)
    # Each shard is only a few pixels across and both idle animations move.
    # Select its saturated core, excluding the halo on the sandstone.
    other = [i for i in range(3) if i != emitter_channel]
    pixels = sorted(patch.getdata(), key=lambda rgb: rgb[emitter_channel] - max(rgb[i] for i in other))
    return tuple(round(median(channel)) for channel in zip(*pixels[-10:]))


def compare(frames):
    surfaces = [
        ("noon", "sandstone floor", (389, 323, 571, 365), None, 8),
        ("noon", "white concrete", (521, 224, 591, 265), None, 14),
        ("noon", "terracotta", (369, 224, 425, 264), None, 14),
        ("noon", "blue wool", (446, 258, 494, 275), None, 16),
        ("night", "lit floor", (389, 323, 571, 365), None, 16),
        ("night", "sea lantern", (516, 280, 529, 293), None, 16),
        ("night", "terra crystal", (472, 282, 484, 300), 1, 20),
        ("night", "ignis crystal", (434, 283, 446, 301), 0, 20),
    ]
    images = {(time, view): load(frames, time, view) for time in ("noon", "night", "roof")
              for view in ("direct", "reflected")}
    for time, name, box, channel, tolerance in surfaces:
        direct, reflected = (sample(images[time, view], box, channel) for view in ("direct", "reflected"))
        print(time, name, "direct", direct, "reflected", reflected)
        assert max(abs(a - b) for a, b in zip(direct, reflected)) <= tolerance, name

    # Compare the shadow interior where the added overhead slab darkens the directly viewed floor.
    def luma(image, point):
        r, g, b = image.getpixel(point)
        return (r + 2 * g + b) / 4

    drops = []
    for y in range(305, 369, 2):
        for x in range(310, 650, 2):
            point = x, y
            native = luma(images["noon", "direct"], point) - luma(images["roof", "direct"], point)
            if native >= 20:
                reflected = luma(images["noon", "reflected"], point) - luma(images["roof", "reflected"], point)
                drops.append((native, reflected))
    assert len(drops) >= 150, f"No direct shadow on the floor ({len(drops)} matching pixels)"
    direct, reflected = (median(values) for values in zip(*drops))
    print("Roof shadow", len(drops), "samples, direct drop", direct, "reflected drop", reflected)
    assert abs(reflected - direct) <= 12 and reflected >= 15, "Reflected shadow did not match"


if __name__ == "__main__":
    compare(Path(sys.argv[1]) / "minecraft/bliss-frames")
