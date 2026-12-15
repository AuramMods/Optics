"""Verify moving Create caster depth independently of the visible machine mesh."""

import re
import sys
from itertools import combinations
from pathlib import Path

from PIL import Image, ImageChops


def probes(trace):
    return re.findall(r"Optics shadow probe tiles=(\d+) reused=(\d+) confirmed=(\d+) voxy=(\d+) moving=(\d+)", trace)


def capture(trace, label):
    before, marker, after = trace.partition(f"QA_COMMAND capture create-shadow-{label} |")
    assert marker, f"Missing Create shadow capture {label}"
    return before, after


def floor(work, label):
    frames = work / "client" / "minecraft" / "bliss-frames"
    with Image.open(frames / f"create-shadow-{label}.png") as image:
        assert image.size == (1280, 720)
        return image.convert("RGB").crop((390, 228, 870, 310))


def shadow_pixels(open_sky, image):
    return {index for index, rgb in enumerate(ImageChops.subtract(open_sky, image).getdata()) if sum(rgb) > 58}


def verify(work):
    trace = (work / "client" / "console.log").read_text()
    states = [line for line in trace.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 2 and all("dimension=minecraft:the_nether" in state and "visible=0 focused=0 gl=0" in state
                                   for state in states)
    assert "AuramBliss QA disabled AppKit activation" in trace
    assert "OpenAL initialized on device No Output" in trace
    assert "QA client activations: 0" in (work / "foreground.log").read_text()
    assert re.search(r"\[Server thread/INFO\].*OPTICS_SHADOW_ARM_ASSEMBLED", trace), "Create failed to assemble the arm"

    warm = capture(capture(trace, "a")[1], "d")[0]
    depths = probes(warm)
    assert len(depths) >= 2 and len(set(depths)) == 1, f"Terrain or Voxy rerendered during bearing motion: {depths}"
    assert depths[-1][:2] == ("1", "1") and depths[-1][-1] == "1"
    poses = re.findall(r"Optics Create contraption probe entity=([\w-]+).*rotation=\(([^)]+)\).*uploads=(\d+)", warm)
    assert len({entity for entity, _, _ in poses}) == 1 and len({rotation for _, rotation, _ in poses}) >= 2
    assert len({uploads for _, _, uploads in poses}) == 1

    blocked = capture(capture(trace, "d")[1], "occluded")[0]
    assert "passingApertures=0" in blocked
    hidden = probes(blocked.split("passingApertures=0", 1)[1])
    assert hidden and all(probe == ("0", "0", *depths[-1][2:4], "0") for probe in hidden), hidden
    absent = probes(capture(trace.split(" run setblock 160 86 4 minecraft:air |", 1)[1], "removed")[0])
    assert absent and absent[-1][0] == "1" and absent[-1][-1] == "0"

    open_sky = floor(work, "open")
    footprints = [shadow_pixels(open_sky, floor(work, label)) for label in "abcd"]
    assert min(map(len, footprints)) > 800
    motion = max(len(first ^ second) for first, second in combinations(footprints, 2))
    assert motion > 1200, f"Expected a moving shadow silhouette, got {motion} changed pixels"
    assert len(shadow_pixels(open_sky, floor(work, "revealed"))) > 800
    assert len(shadow_pixels(open_sky, floor(work, "removed"))) < 300, "The removed arm left depth in the motion tile"
    print(f"The bearing shadow changed {motion:,} floor pixels while uploads stayed at {poses[-1][-1]}.")
    print(f"The static tile held at {depths[-1][2]} confirmed rasters while the arm turned.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
