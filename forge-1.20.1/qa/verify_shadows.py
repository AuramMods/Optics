"""Verify destination sunlight and cached shadow tiles in the real Bliss replay."""

import re
import sys
from pathlib import Path

from PIL import Image, ImageChops


def shadow_footprint(shaded, open_sky):
    bounds = (292, 220, 970, 332)
    delta = ImageChops.subtract(open_sky.crop(bounds), shaded.crop(bounds))
    width = delta.width
    pixels = {(i % width, i // width) for i, rgb in enumerate(delta.getdata()) if sum(rgb) > 58}
    largest = []
    while pixels:
        component = [pixels.pop()]
        for x, y in component:
            for point in ((x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)):
                if point in pixels:
                    component.append(point)
                    pixels.remove(point)
        if len(component) > len(largest):
            largest = component
    assert len(largest) > 700, f"Expected a coherent shadow on the receiving floor, got {len(largest)} pixels"
    return len(largest), bounds[0] + sum(x for x, _ in largest) / len(largest)


def probes(trace):
    return re.findall(r"Optics shadow probe tiles=(\d+) reused=(\d+) confirmed=(\d+)", trace)


def verify(work):
    client = work / "client"
    trace = (client / "console.log").read_text()
    assert "AuramBliss QA disabled AppKit activation" in trace
    assert "OpenAL initialized on device No Output" in trace
    assert "QA client activations: 0" in (work / "foreground.log").read_text()
    states = [line for line in trace.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 2 and all("visible=0 focused=0 gl=0" in line for line in states)
    assert "dimension=minecraft:the_nether" in states[0]

    warm = probes(trace.split("QA_COMMAND capture noon-shadow")[0])
    assert len(warm) >= 2 and warm[-1] == warm[-2], "The parked noon tile was rebuilt"
    assert warm[-1][:2] == ("1", "1") and int(warm[-1][2]) > 0
    occluded = trace.split(" run fill -4 81 2 4 92 2 minecraft:stone |", 1)[1].split("QA_COMMAND capture occluded", 1)[0]
    assert "passingApertures=0" in occluded
    occluded_draws = probes(occluded)
    assert len(occluded_draws) >= 2 and occluded_draws[-1][:2] == ("0", "0"), "Covered aperture requested a shadow tile"
    assert len({count for _, _, count in occluded_draws}) == 1, "A fully covered opening rendered a dirty tile"
    reopened = probes(trace.split("QA_COMMAND capture occluded", 1)[1].split("QA_COMMAND capture revealed", 1)[0])
    assert reopened and reopened[-1][:2] == ("1", "1") and int(reopened[-1][2]) > int(occluded_draws[-1][2])

    frames = {}
    for name in ("noon-shadow", "noon-open", "afternoon-shadow", "afternoon-open", "occluded", "revealed"):
        with Image.open(client / "minecraft" / "bliss-frames" / f"{name}.png") as source:
            assert source.size == (1280, 720)
            frames[name] = source.convert("RGB")
    noon, noon_x = shadow_footprint(frames["noon-shadow"], frames["noon-open"])
    afternoon, afternoon_x = shadow_footprint(frames["afternoon-shadow"], frames["afternoon-open"])
    revealed, revealed_x = shadow_footprint(frames["revealed"], frames["noon-open"])
    assert noon_x - afternoon_x > 100, "The destination sun did not move the shadow in the expected direction"
    assert abs(noon_x - revealed_x) < 12 and 0.8 < revealed / noon < 1.2
    print(f"Noon shadow covered {noon:,} pixels. Afternoon moved the {afternoon:,}-pixel shadow {noon_x - afternoon_x:.0f} px left.")
    print(f"The dirty tile reached {reopened[-1][2]} confirmed renders after reveal, up from {occluded_draws[-1][2]} behind the wall.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
