"""Verify a plume above a portal destination fire and its decay after removal."""

import re
import sys
from pathlib import Path

from PIL import Image, ImageChops


def verify(work):
    client = work / "client"
    console = (client / "console.log").read_text()
    states = [line for line in console.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 3 and all(
        "dimension=minecraft:the_nether" in state and "visible=0 focused=0 gl=0" in state
        for state in states
    ), states
    assert len({re.search(r"pipeline=(\d+)", state)[1] for state in states}) == 1, states
    assert "OpenAL initialized on device No Output" in console
    assert "QA client activations: 0" in (client / "focus-audit.log").read_text()

    frames = client / "minecraft" / "bliss-frames"
    blue = []
    for state in ("clear", "lit", "decayed"):
        with Image.open(frames / f"remote-vapor-{state}.png") as frame:
            assert frame.size == (1280, 720), frame.size
            blue.append(frame.convert("RGB").getchannel("B"))

    clear, lit, decayed = blue
    threshold = [0] * 36 + [255] * 220
    above_fire = ImageChops.multiply(
        ImageChops.subtract(lit, clear).point(threshold),
        ImageChops.subtract(lit, decayed).point(threshold),
    )
    changed = above_fire.crop((486, 12, 758, 222)).histogram()[255]
    outside = above_fire.crop((64, 460, 400, 695)).histogram()[255]
    residue = ImageChops.difference(clear, decayed).crop((486, 12, 758, 222)).histogram()
    assert changed > 20000 and outside < 100, (changed, outside)
    assert sum(residue[9:]) < sum(residue) * 0.05, residue
    print(f"Plume appeared in {changed} pixels above the destination fire and decayed after removal.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
