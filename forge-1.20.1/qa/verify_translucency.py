"""Verify the portal pool and stacked glass replay with the AuramBliss probe."""

import json
import re
import sys
from pathlib import Path

from PIL import Image, ImageStat


def average(frame, region):
    width, height = frame.size
    left, top, right, bottom = region
    box = (round(left * width), round(top * height), round(right * width), round(bottom * height))
    return ImageStat.Stat(frame.crop(box)).mean


def verify(work):
    log = (work / "console.log").read_text()
    assert "Portal edge set to plain." in log and "Removed linked portal " in log
    assert "No portal found." not in log and "Could not draw the AuramBliss portal" not in log
    states = [line for line in log.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 2 and all("visible=0 focused=0 gl=0" in state for state in states)
    assert log.count("Creating pipeline for dimension") == 1

    captures = work / "minecraft" / "bliss-frames"
    frames = {}
    for label in ("dry", "wet", "destination-glass", "source-glass", "opaque-in-front", "direct-wet"):
        with Image.open(captures / f"{label}.png") as capture:
            frames[label] = capture.convert("RGB")

    marked_floor = (0.42, 0.29, 0.58, 0.40)
    dry = average(frames["dry"], marked_floor)
    wet = average(frames["wet"], marked_floor)
    assert dry[0] - wet[0] > 12.0 and wet[0] > 60.0, "Water should attenuate the floor and leave it visible"
    local_floor = (0.05, 0.51, 0.22, 0.70)
    before = average(frames["dry"], local_floor)
    after = average(frames["wet"], local_floor)
    assert max(abs(a - b) for a, b in zip(before, after)) < 6.0, "Water affected the source floor"

    overlap = (0.601, 0.015, 0.65, 0.09)
    without_glass = average(frames["wet"], overlap)
    destination = average(frames["destination-glass"], overlap)
    source = average(frames["source-glass"], overlap)
    def green_bias(rgb):
        return rgb[1] - (rgb[0] + rgb[2]) / 2

    assert green_bias(destination) - green_bias(without_glass) > 8.0, "The lime destination glass should be visible"
    assert source[0] - destination[0] > 40.0, "The red source glass should cover destination glass"

    occluded = (0.44, 0.21, 0.55, 0.31)
    unobstructed = average(frames["wet"], occluded)
    blocker = average(frames["opaque-in-front"], occluded)
    assert blocker[2] - unobstructed[2] > 15.0, "The blue opaque wall should cover the water"

    profile = next(row for row in json.loads((work / "profiles.json").read_text()) if row["label"] == "wet-final")
    passes = next(event["context"] for event in profile["events"] if event["event"] == "render_pass_timing")
    count = passes["frames"]
    assert count >= 90 and passes["gl"] == 0
    for name in ("composite1", "composite3", "composite5", "composite6", "final"):
        assert passes["fullscreenDraws"][name] == count, f"Wrong invocation count for {name}"

    after_fill = log.split("QA_COMMAND server fill 155 82 2 165 83 12 minecraft:water |", 1)[1]
    warm = after_fill.split("QA_COMMAND server fill 157 84 2 159 89 2 minecraft:lime_stained_glass |", 1)[0]
    uploads = re.findall(r"Optics terrain probe draws=\d+ passingApertures=1 uploads=(\d+).* gl=0", warm)
    assert len(uploads) >= 3 and len(set(uploads[-3:])) == 1, "Static water should reuse resident geometry"

    print(f"Floor red {dry[0]:.1f} dry, {wet[0]:.1f} flooded")
    print(f"Glass overlap green bias {green_bias(without_glass):.1f} clear, {green_bias(destination):.1f} with lime glass,"
          f" red {source[0]:.1f} with foreground red glass")
    print(f"Static uploads held at {uploads[-1]}. One composite and final pass per frame over {count} frames.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
