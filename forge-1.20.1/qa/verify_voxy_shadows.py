"""Verify that an off-camera Voxy mesh casts into the shared portal shadow atlas."""

import re
import sys
from pathlib import Path

from PIL import Image

from verify_shadows import shadow_footprint


def probes(trace):
    return re.findall(r"Optics shadow probe tiles=(\d+) reused=(\d+) confirmed=(\d+) voxy=(\d+)", trace)


def trace_before_capture(trace, name):
    before, capture, _ = trace.partition(f"QA_COMMAND capture {name} |")
    assert capture, f"Missing capture {name}"
    return before


def frame(work, name):
    with Image.open(work / "client" / "minecraft" / "bliss-frames" / f"{name}.png") as image:
        assert image.size == (1280, 720)
        return image.convert("RGB")


def verify(work):
    trace = (work / "client" / "console.log").read_text()
    states = [line for line in trace.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 2 and all("dimension=minecraft:the_nether" in state and "visible=0 focused=0 gl=0" in state
                                   for state in states)
    assert "AuramBliss QA disabled AppKit activation" in trace
    assert "OpenAL initialized on device No Output" in trace
    assert "QA client activations: 0" in (work / "client" / "focus-audit.log").read_text()
    assert "Could not draw destination sunlight casters" not in trace

    initial = probes(trace_before_capture(trace, "voxy-shadow"))
    assert len(initial) >= 2 and initial[-1] == initial[-2], "The warmed tile should reuse its cached caster depth"
    assert initial[-1][:2] == ("1", "1") and int(initial[-1][-1]) > 0
    open_sky = probes(trace_before_capture(trace, "voxy-shadow-open"))
    assert int(open_sky[-1][-1]) > int(initial[-1][-1]), "Removing the distant roof must invalidate Voxy caster depth"
    covered = trace_before_capture(trace, "voxy-shadow-occluded").split("QA_COMMAND capture voxy-shadow-open |", 1)[1]
    blocked = covered.find("passingApertures=0")
    assert blocked >= 0
    covered = covered[blocked:]
    assert "Optics Voxy portal probe" not in covered, "A covered aperture should skip Voxy traversal and draws"
    hidden = probes(covered)
    assert len(hidden) >= 2 and len({(confirmed, voxy) for _, _, confirmed, voxy in hidden}) == 1
    revealed_trace = trace_before_capture(trace, "voxy-shadow-revealed")
    revealed_segment = revealed_trace.split("QA_COMMAND capture voxy-shadow-occluded |", 1)[1]
    assert "Optics Voxy portal probe" in revealed_segment, "Uncovering the aperture must resume Voxy rendering"
    assert "Voxy render system created" not in revealed_segment, "Uncovering should reuse the resident Voxy renderer"
    revealed = probes(revealed_trace)
    assert int(revealed[-1][-1]) > int(hidden[-1][-1])

    lit = frame(work, "voxy-shadow-open")
    original, original_x = shadow_footprint(frame(work, "voxy-shadow"), lit)
    restored, restored_x = shadow_footprint(frame(work, "voxy-shadow-revealed"), lit)
    assert abs(original_x - restored_x) < 16 and 0.75 < restored / original < 1.25
    print(f"The Voxy roof cast over {original:,} pixels. Its restored shadow covered {restored:,} pixels.")
    print(f"Voxy shadow raster count was {hidden[-1][-1]} behind the wall and {revealed[-1][-1]} after reveal.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
