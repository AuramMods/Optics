"""Check Create rotation and mesh reuse in the 1280x720 portal fixture."""

import re
import sys
from itertools import combinations
from pathlib import Path

from PIL import Image, ImageChops


console = Path(sys.argv[1])
frames = console.parent / "minecraft" / "bliss-frames"
text = console.read_text()
pattern = r"Optics Create probe block=Block\{create:cogwheel\} speed=([\d.-]+) angle=([\d.Ee+-]+) uploads=(\d+)"


def samples(section):
    return [(float(speed), float(angle), int(uploads)) for speed, angle, uploads in re.findall(pattern, section)]


before, _, tail = text.partition("QA_COMMAND capture cog-stopped |")
powered, _, after = tail.partition("QA_COMMAND server setblock 226 82 14 minecraft:air")
steady = powered.partition("QA_COMMAND capture cog-moving-a |")[2]
moving = [sample for sample in samples(steady) if abs(sample[0]) == 16.0]
assert len({angle for _, angle, _ in moving}) >= 3, "Expected different cog angles at 16 RPM"
assert len({uploads for _, _, uploads in moving}) == 1, f"Cog uploaded geometry while turning: {moving}"
assert any(speed == 0 for speed, _, _ in samples(before)), "Cog was missing while stopped"
assert any(speed == 0 for speed, _, _ in samples(after)), "Cog did not stop when the motor was removed"


def capture(label):
    with Image.open(frames / f"cog-{label}.png") as image:
        assert image.size == (1280, 720), f"Unexpected replay size {image.size}"
        return image.convert("RGB").crop((540, 315, 620, 401))


def changed_pixels(first, second):
    return sum(max(pixel) > 10 for pixel in ImageChops.difference(first, second).getdata())


powered_images = [capture(f"moving-{frame}") for frame in ("a", "b", "c")]
moving_pixels = max(changed_pixels(a, b) for a, b in combinations(powered_images, 2))
assert moving_pixels > 60, f"No visible rotation in the powered frames: {moving_pixels} pixels"
assert changed_pixels(capture("stopped"), capture("stopped-again")) < moving_pixels, "The stopped frame changed more than the moving cog"
print(f"Verified Create's 16 RPM cog, {moving_pixels} changed pixels, and stable geometry uploads.")
