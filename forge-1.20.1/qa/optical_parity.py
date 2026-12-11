"""Generate paired native/half-resolution glass replays or verify their optical layers."""
import argparse
from pathlib import Path
import re

from PIL import Image, ImageChops, ImageStat


QA = Path(__file__).resolve().parent
NEAR = ("dry", "wet", "destination-glass", "source-glass", "opaque-in-front")
LOD = ("distant-wet", "distant-glass")
DENSITY = "server execute as @p at @s run optics style nearest density "


def scene(distant):
    fixture = QA / ("voxy-translucency.txt" if distant else "translucency.txt")
    labels = LOD if distant else NEAR
    for line in fixture.read_text().splitlines():
        print(line)
        if line.endswith("run optics edge plain"):
            print(DENSITY + "0.5")
        if line.startswith("capture ") and line[8:] in labels:
            print(DENSITY + "1")
            print("wait 4")
            print(line + "-native")
            print(DENSITY + "0.5")
            print("wait 4")


def verify(work, distant):
    frames = work / "minecraft/bliss-frames"
    box = (610, 292, 670, 325) if distant else (400, 40, 835, 360)

    def panel(label, region=box):
        with Image.open(frames / (label + ".png")) as frame:
            assert frame.size == (1280, 720)
            return frame.convert("RGB").crop(region)

    for label in LOD if distant else NEAR:
        error = ImageStat.Stat(ImageChops.difference(panel(label), panel(label + "-native"))).mean
        assert max(error) < 4, (label, error)
        print(f"{label} mean absolute RGB difference: " + ", ".join(f"{v:.2f}" for v in error))
    log = (work / "console.log").read_text()
    assert "captured=true" in log and "QA_COMMAND_ERROR" not in log
    assert log.count("Creating pipeline for dimension") == 1
    assert "QA client activations: 0" in (work / "focus-audit.log").read_text()
    if distant:
        hits = {label: (int(wet), float(depth), float(water)) for label, wet, depth, water in
                re.findall(r"QA_PORTAL_LAYER ([\w-]+) covered=\d+ wet=(\d+) opticalDepth=([\d.]+) water=([\d.]+) gl=0", log)}
        assert hits["distant-dry"] == (0, 0, 0)
        assert hits["distant-wet-upper"][0] > 100 and hits["distant-wet-upper"][2] > 2
        assert hits["distant-glass"][1] > 0.5
        assert hits["near-wet"][0] > 100 and 1 < hits["near-wet"][2] < 10
        assert max(ImageStat.Stat(ImageChops.difference(panel("distant-wet"), panel("distant-glass"))).mean) > 5
    else:
        region = (769, 11, 832, 65)
        wet, glass, front = [ImageStat.Stat(panel(label, region)).mean for label in
                             ("wet", "destination-glass", "source-glass")]
        assert glass[1] / glass[0] > 1.3 * wet[1] / wet[0]
        assert front[0] > glass[0] + 40
        floor = (538, 209, 742, 288)
        dry, wet = [ImageStat.Stat(panel(label, floor)).mean for label in ("dry", "wet")]
        assert dry[0] - wet[0] > 12


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("scene", choices=("near", "voxy"))
    parser.add_argument("--verify", type=Path, metavar="REPLAY")
    args = parser.parse_args()
    if args.verify:
        verify(args.verify, args.scene == "voxy")
    else:
        scene(args.scene == "voxy")
