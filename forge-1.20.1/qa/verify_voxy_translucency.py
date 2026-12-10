"""Verify the Voxy shoreline and the portal accumulation buffer."""
import argparse
import json
import re
from pathlib import Path

from PIL import Image, ImageStat


def average(root, capture, box):
    with Image.open(root / "minecraft" / "bliss-frames" / (capture + ".png")) as frame:
        assert frame.size == (1280, 720), "This replay uses a 1280x720 framebuffer"
        return ImageStat.Stat(frame.convert("RGB").crop(box)).mean


def verify(work, dedicated):
    log = (work / "console.log").read_text()
    assert "Failed to compile shader patch" not in log
    assert "Voxy could not draw destination translucent terrain" not in log
    states = [line for line in log.splitlines() if line.startswith("QA_STATE ")]
    assert states and all("visible=0 focused=0 gl=0" in line for line in states)
    assert log.count("Creating pipeline for dimension") == 1

    layers = {}
    for result in re.finditer(
        r"QA_PORTAL_LAYER ([\w-]+) covered=(\d+) wet=(\d+) opticalDepth=([\d.]+) water=([\d.]+) gl=(\d+)", log
    ):
        label, covered, wet, optical_depth, water, error = result.groups()
        assert int(covered) > 0 and error == "0", f"Invalid portal sample in {label}"
        layers[label] = (int(wet), float(optical_depth), float(water))

    if dedicated:
        assert all("dimension=minecraft:the_nether" in line for line in states)
        assert layers["dedicated-wet"][0] > 100 and layers["dedicated-wet"][2] > 2
        average(work, "dedicated-wet", (615, 323, 665, 357))
    else:
        assert "Test passed" in log and "No portal found." not in log
        assert layers["distant-dry"] == (0, 0.0, 0.0)
        assert layers["distant-wet-upper"][0] > 100 and layers["distant-wet-upper"][2] > 2
        assert layers["distant-glass"][1] > 0.5
        assert layers["near-wet"][0] > 100 and 1.0 < layers["near-wet"][2] < 10.0
        assert layers["near-wet-upper"][0] > 100 and 1.0 < layers["near-wet-upper"][2] < 16.0
        dry = average(work, "distant-dry", (615, 323, 665, 357))
        wet = average(work, "distant-wet", (615, 323, 665, 357))
        assert dry[0] - wet[0] > 10, "Water should darken the marked floor"
        clear_glass_region = average(work, "distant-wet", (610, 292, 670, 325))
        glass = average(work, "distant-glass", (610, 292, 670, 325))
        assert glass[1] - clear_glass_region[1] > 3, "The distant lime glass should appear green"
        average(work, "direct-wet", (615, 323, 665, 357))
        phase = log.split("QA_COMMAND capture distant-dry", 1)[1].split("QA_COMMAND capture distant-glass", 1)[0]
        uploads = re.findall(r"Optics terrain probe draws=\d+ passingApertures=1 uploads=(\d+)", phase)
        assert len(uploads) >= 2 and len(set(uploads)) == 1, "Distant edits should stay outside Optics near meshes"

        if "QA_COMMAND capture distant-wet-still " in log:
            before, quiet = phase.split("QA_COMMAND capture distant-wet ", 1)
            stationary, edited = quiet.split("QA_COMMAND capture distant-wet-still ", 1)

            def counts(interval):
                return [int(value) for value in re.findall(r"gl=0 listBuilds=(\d+)", interval)]

            dry_builds, wet_builds, glass_builds = (counts(interval) for interval in (before, stationary, edited))
            assert len(wet_builds) >= 3 and max(wet_builds) - min(wet_builds) <= 2, wet_builds
            assert dry_builds and glass_builds and wet_builds[0] > dry_builds[0] and glass_builds[-1] > wet_builds[-1]
            print(f"Voxy reused its draw list across {len(wet_builds)} stationary samples and rebuilt after both edits.")

    profile_label = "dedicated-final" if dedicated else "distant-final"
    profile = next(row for row in json.loads((work / "profiles.json").read_text()) if row["label"] == profile_label)
    passes = next(event["context"] for event in profile["events"] if event["event"] == "render_pass_timing")
    for name in ("composite1", "composite3", "composite5", "composite6", "final"):
        assert passes["fullscreenDraws"][name] == passes["frames"] >= 90 and passes["gl"] == 0

    print(f"Verified portal layer samples {layers}")
    print(f"One Bliss composite and presentation per frame across {passes['frames']} frames")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("work", type=Path)
    parser.add_argument("--dedicated", action="store_true")
    args = parser.parse_args()
    verify(args.work, args.dedicated)
