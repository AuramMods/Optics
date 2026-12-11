"""Compare real portal lighting invocations at fixed coverage and check the lit wall and UV grid."""
import re
import sys
from pathlib import Path
from statistics import median

from PIL import Image, ImageChops, ImageStat

work = Path(sys.argv[1])
log = (work / "console.log").read_text()
frames = work / "minecraft/bliss-frames"
rates = {}
for label in ("native", "three-quarters", "half", "direct-again", "uv-grid", "grid-oblique", "grid-oblique-clear"):
    phase, found, log = log.partition("QA_COMMAND capture lit-" + label + " |")
    assert found, label
    rows = re.findall(r"Optics lighting samples shaded=(\d+) reconstructed=(\d+) held=0 frames=60 gl=0", phase)
    assert len(rows) >= 2, (label, rows)
    # The first interval may straddle a style or viewpoint change.
    rates[label] = median(int(n) / 60 for n, _ in rows[1:])
    with Image.open(frames / f"lit-{label}.png") as image:
        if label in ("native", "half", "three-quarters", "direct-again"):
            r,g,b = image.convert("RGB").getpixel((605,360))
            assert r > 2*g and b > 2*g, (label,r,g,b)
native = rates["native"]
assert .50 < rates["three-quarters"]/native < .65, rates
assert .20 < rates["half"]/native < .34, rates
assert abs(rates["direct-again"]/native - 1) < .02, rates
assert 47 <= rates["uv-grid"] <= 50 and 35 <= rates["grid-oblique"] <= 80, rates
with Image.open(frames / "lit-grid-oblique.png") as grid, Image.open(frames / "lit-grid-oblique-clear.png") as clear:
    crop = (570, 320, 690, 390)
    assert max(ImageStat.Stat(ImageChops.difference(grid.convert("RGB").crop(crop), clear.convert("RGB").crop(crop))).mean) > 3
print("Median actual lit samples per presentation:", rates)
