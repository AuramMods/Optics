"""Check the reflected markers, operator settings, and pipeline count in release-pixel-mirror.txt."""
import re
import sys
from pathlib import Path

from PIL import Image

work = Path(sys.argv[1])
log = (work / "console.log").read_text()
styles = [line for line in log.splitlines() if "[minecraft/MinecraftServer]: Portal style " in line]
expected = ["columns:48", "rows:64", 'filter:"NEAREST"', 'hold:"SURFACE_LOCKED"', "fps:30.0f"]
assert any(all(field in style for field in expected) for style in styles), styles
audit = re.search(r"QA_PIPELINE presentations=(\d+) mismatches=0\b", log)
assert audit and int(audit[1]) > 0, "Missing mirror pipeline audit"


def markers(label):
    with Image.open(work / "minecraft/bliss-frames" / f"{label}.png") as frame:
        assert frame.size == (1280, 720)
        pixels = frame.convert("RGB").crop((470, 280, 810, 500)).getdata()
        red = sum(r > 35 and r > 1.6 * max(g, b) for r, g, b in pixels)
        yellow = sum(r > 65 and g > 45 and r < 2 * g and min(r, g) > 1.7 * b for r, g, b in pixels)
        return red, yellow


visible = markers("pixel-mirror-release")
removed = markers("mirror-removed")
assert min(visible) > 1000 and max(removed) < 100, (visible, removed)
print(f"48×64 mirror at a 30 Hz cap: {visible} red/yellow pixels, {removed} after removal, "
      f"one pipeline per presentation across {audit[1]} frames.")
