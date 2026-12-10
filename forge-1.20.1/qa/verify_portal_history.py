"""Check the ownership buffers and the first presented frame after a portal closes."""

import json
import re
import sys
from pathlib import Path
from statistics import median

from PIL import Image, ImageChops


def verify(work):
    console = (work / "console.log").read_text()
    assert "Portal shape set to ring(outer=1,inner=0.53)." in console, "The panning fixture did not create a ring"
    assert "Portal edge set to wispy." in console, "Animated portal edges were disabled"
    assert "QA_COMMAND_ERROR" not in console, "The replay recorded an error"
    states = {label: (state, int(current), int(previous)) for label, state, current, previous in re.findall(
        r"QA_PORTAL_FRAME history-(\w+) state=(\w+) owners=(\d+) previous=(\d+)", console)}
    assert set(states) == {"open", "steady", "close", "idle"}, f"Missing ownership transitions: {states}"
    assert states["open"][0] == "open" and states["open"][1] > 0 and states["open"][2] == 0, states["open"]
    steady = set(states["steady"][1:])
    assert states["steady"][0] == "steady" and len(steady) == 2 and 0 not in steady, states["steady"]
    assert states["open"][1] in steady, "Opening allocated a different ownership texture"
    assert states["close"][0:2] == ("close", 0) and states["close"][2] in steady, states["close"]
    assert states["idle"] == ("idle", 0, 0), states["idle"]

    def capture(label):
        with Image.open(work / "minecraft" / "bliss-frames" / f"history-{label}.png") as image:
            assert image.size == (1280, 720), f"Unexpected size for {label}: {image.size}"
            return image.convert("RGB").crop((150, 80, 1130, 620))

    held = capture("steady")
    assert ImageChops.difference(held, capture("panned")).getbbox(), "Camera pan did not change the frame"
    after = capture("close")
    idle = capture("idle")
    opened = ImageChops.difference(held, idle)
    resolved = ImageChops.difference(after, idle)
    relevant = [sum(close) for open_color, close in zip(opened.getdata(), resolved.getdata()) if sum(open_color) > 70]
    assert len(relevant) >= 5000, "Too little contrasting portal area in the held frame"
    assert median(relevant) <= 25, f"The first closed frame retained portal color (median RGB error {median(relevant)})"

    profiles = json.loads((work / "profiles.json").read_text())
    pan = next(entry for entry in profiles if entry["label"] == "history-pan")
    timing = next(event["context"] for event in pan["events"] if event["event"] == "frame_timing")
    assert timing["movingCamera"] and timing["frame"]["samples"] == 90 and timing["gl"] == 0, timing
    print(f"Verified alternating ownership textures, panning, and first-frame closure on {len(relevant):,} pixels.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
