"""Verify nested refreshes against original presentations and test an occluder in the parent world."""
import re
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageStat

work = Path(sys.argv[1])
phase = (work / "console.log").read_text().split("QA_COMMAND capture nested-half |")[0].rsplit("nearest ratio 0.5 |", 1)[-1]
for depth, held in ((1, 60), (2, 0)):
    samples = re.findall(rf"Optics cached path=\S+ depth={depth} refreshed=60 held={held} presentations=120", phase)
    assert samples, (depth, phase[-2000:])

def panel(name):
    with Image.open(work / "minecraft" / "bliss-frames" / (name + ".png")) as image:
        return image.convert("RGB").crop((615, 340, 666, 380))

clear = panel("nested-half")
for name in ("nested-blocked", "nested-removed"):
    delta = ImageStat.Stat(ImageChops.difference(clear, panel(name))).mean
    assert max(delta) > 30, (name, delta)
delta = ImageStat.Stat(ImageChops.difference(clear, panel("nested-revealed"))).mean
assert max(delta) < 5, delta
print("Parent and child each refreshed 60 times in 120 presentations. The parent-world blocker hid the remote panel and removal revealed it again.")
