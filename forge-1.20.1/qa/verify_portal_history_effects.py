"""Validate temporal radiance and motion against the striped exit and unchanged parent sky."""
from pathlib import Path
from statistics import median
import sys

from PIL import Image, ImageStat

work = Path(sys.argv[1])
frames = work / "minecraft/bliss-frames"


def region(label, rect):
    with Image.open(frames / f"{label}.png") as image:
        return ImageStat.Stat(image.convert("RGB").crop(rect)).mean


def magenta(label):
    r, g, b = region("history-" + label, (575, 330, 595, 355))
    return (r + b) / 2 - g


initial, change, trail, settled = map(magenta, ("initial", "change", "trail", "settled"))
assert initial > 60 and initial + 4 > change > trail + 10 > settled + 35, (initial, change, trail, settled)
assert settled < -48 and abs(magenta("fade-final") - magenta("clear")) < 5
fading = [magenta(f"fade-{i}") for i in range(6)]
assert any(settled + 12 < value < initial - 12 for value in fading), fading
assert all(b + 4 >= a for a, b in zip(fading, fading[1:])), fading
sky = [region(name, (750, 320, 800, 370)) for name in ("history-initial", "history-trail", "history-fade-final")]
assert max(max(c) - min(c) for c in zip(*sky)) < 5, sky


def intermediate(label):
    with Image.open(frames / f"shutter-{label}.png") as image:
        pixels = list(image.convert("L").crop((565, 320, 666, 380)).getdata())
    columns = [median(pixels[x::101]) for x in range(101)]
    return sum(40 < x < 100 for x in columns) / len(columns)


rest = intermediate("rest")
moving = median(intermediate("moving-" + n) for n in "abc")
control = median(intermediate("control-" + n) for n in "abc")
assert moving > max(rest, control) + 0.15, (moving, control, rest)
print(f"Trail and fade passed. Intermediate stripe samples: rest {rest:.1%}, moving shutter {moving:.1%}, moving control {control:.1%}.")
