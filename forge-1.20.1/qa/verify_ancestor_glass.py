"""Verify near and Voxy glass in the segment before a nested portal."""

import json
import re
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageStat


def console(work):
    trace = (work / "client" / "console.log").read_text()
    assert "Optics nested portal probe depth=2 inactive=false gl=0" in trace
    assert "OpenAL initialized on device No Output" in trace
    assert "QA client activations: 0" in (work / "client" / "focus-audit.log").read_text()
    states = [line for line in trace.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 2 and all("visible=0 focused=0 gl=0" in state for state in states)
    return trace


def verify_near(work):
    trace = console(work)
    frames = work / "client" / "minecraft" / "bliss-frames"
    panel = (615, 340, 666, 380)
    images = []
    for phase in ("clear", "front", "behind", "cleaned"):
        with Image.open(frames / f"ancestor-{phase}.png") as frame:
            assert frame.size == (1280, 720)
            images.append(frame.convert("RGB").crop(panel))
    clear, front, behind, cleaned = images
    attenuation = [
        original - tinted for original, tinted in zip(ImageStat.Stat(clear).mean, ImageStat.Stat(front).mean)
    ]
    assert min(attenuation) > 19, attenuation
    for image in (behind, cleaned):
        difference = ImageStat.Stat(ImageChops.difference(clear, image)).mean
        assert max(difference) < 3, difference
    for row in trace.splitlines():
        if row.startswith("QA_EVT ") and '"render_pass_timing"' in row:
            timing = json.loads(row.removeprefix("QA_EVT "))["context"]
            assert timing["gpu"]["draw/final"]["samples"] == timing["frames"] and timing["gl"] == 0
            break
    else:
        raise AssertionError("Missing frame pass profile")
    print(f"Near glass attenuated the nested panel by at least {min(attenuation):.1f}/255 per channel.")


def verify_voxy(work):
    trace = console(work)
    samples = dict(re.findall(r"QA_PORTAL_LAYER ancestor-voxy-(\w+) covered=1000 wet=0 opticalDepth=([\d.]+) water=0.000000 gl=0",
                              trace))
    assert set(samples) == {"clear", "glass", "behind"}, samples
    assert float(samples["glass"]) > 0.3 and all(float(samples[phase]) < 0.01 for phase in ("clear", "behind")), samples
    print(f"Voxy glass reached optical depth {samples['glass']} before the child aperture and zero behind it.")


if __name__ == "__main__":
    verify_near(Path(sys.argv[1]))
    verify_voxy(Path(sys.argv[2]))
