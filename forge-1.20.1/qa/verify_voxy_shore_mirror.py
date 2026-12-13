"""Check that a mirror occludes source-world Voxy water at the 960x540 shoreline fixture."""
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageStat


def sample(name, box):
    with Image.open(frames / f"{name}.png") as image:
        assert image.size == (960, 540)
        return image.convert("RGB").crop(box)


work = Path(sys.argv[1])
frames = work / "minecraft/bliss-frames"
log = (work / "console.log").read_text()
assert "visible=0 focused=0 gl=0" in log
assert "Failed to compile shader patch" not in log and "QA_COMMAND_ERROR" not in log

# The top surface of the distant pool crosses this strip of the reflected yellow wall.
strip = (400, 263, 460, 269)
reference = sample("dry", strip)
r, g, b = ImageStat.Stat(reference).mean
assert r > g > b + 50, "Missing reflected yellow wall in the dry control"
water = sample("open", strip)
sky = sample("open", (300, 263, 360, 269))
assert ImageStat.Stat(water).mean[0] > ImageStat.Stat(sky).mean[0] + 12, "Missing open-water reflection"
for name in ("wet", "wet-2", "wet-3", "wet-4"):
    error = ImageStat.Stat(ImageChops.difference(reference, sample(name, strip))).mean
    assert max(error) < 5, f"Source water crossed the mirror in {name}: {error}"

# Report temporal variation in the grass patch as the subpixel sample changes at a fixed camera.
grass = (315, 315, 375, 360)
low = high = sample("wet", grass)
for name in ("wet-2", "wet-3", "wet-4"):
    current = sample(name, grass)
    low = ImageChops.darker(low, current)
    high = ImageChops.lighter(high, current)
print("Reflected wall matched in all four wet frames. Grass mean RGB ranges:", ImageStat.Stat(ImageChops.subtract(high, low)).mean)
