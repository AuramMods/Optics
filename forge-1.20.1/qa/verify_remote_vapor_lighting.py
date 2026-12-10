"""Check that the same destination plume changes color with nearby LPV emitters."""

import re
import sys
from pathlib import Path

from PIL import Image, ImageStat


def verify(work):
    client = work / "client"
    trace = (client / "console.log").read_text()
    states = [line for line in trace.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 3 and all(
        "dimension=minecraft:the_nether" in state and "visible=0 focused=0 gl=0" in state
        for state in states
    ), states
    assert len({re.search(r"pipeline=(\d+)", state)[1] for state in states}) == 1
    assert "OpenAL initialized on device No Output" in trace
    assert "QA client activations: 0" in (client / "focus-audit.log").read_text()

    colors = []
    for lighting in ("blue", "red", "neutral"):
        path = client / "minecraft" / "bliss-frames" / f"vapor-{lighting}.png"
        with Image.open(path) as frame:
            assert frame.size == (1280, 720)
            colors.append(ImageStat.Stat(frame.convert("RGB").crop((570, 70, 632, 148))).mean)
    blue, red, candles_off = colors
    assert blue[2] - blue[0] > 22 and red[0] - red[2] > 22, colors
    assert red[2] - candles_off[2] > 35, colors
    print(f"Destination candles reversed the plume hue and removing them reduced its blue channel by "
          f"{red[2] - candles_off[2]:.1f}/255.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
