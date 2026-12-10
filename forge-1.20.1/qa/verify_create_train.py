"""Verify the dedicated-server Create train replay with far and near portal cameras."""

import re
import sys
from pathlib import Path

from PIL import Image, ImageChops


def changed_pixels(first, second, region):
    delta = ImageChops.difference(first.crop(region), second.crop(region))
    return sum(red + green + blue > 55 for red, green, blue in delta.getdata())


def verify(work):
    server = (work / "server" / "console.log").read_text()
    client = (work / "client" / "console.log").read_text()
    anchors = re.findall(r"OPTICS_TRAIN_QA dimension=minecraft:overworld anchor=\(([-.\d]+), .*?\) live=(true|false)", server)
    assert len(anchors) > 10 and all(live == "false" for _, live in anchors)
    travel = max(float(x) for x, _ in anchors) - min(float(x) for x, _ in anchors)
    assert travel > 15.0, f"Create did not move the unloaded train far enough ({travel:.1f} blocks)"
    assert "OPTICS_TRAIN_QA removed" in server
    assert "Could not bake portal bogey" not in client and "Could not read Voxy's Create" not in server

    states = [line for line in client.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 2 and all("visible=0 focused=0 gl=0" in line for line in states)
    assert "dimension=minecraft:the_nether" in states[0] and "dimension=minecraft:overworld" in states[1]

    motion = client.split("QA_COMMAND capture train-still", 1)[1].split("QA_COMMAND capture train-moving", 1)[0]
    poses = re.findall(
        r"Optics Create contraption probe entity=([\w-]+) dimension=minecraft:overworld origin=\(([-.\d]+),.*? uploads=(\d+)",
        motion,
    )
    assert len(poses) > 3 and len({uploads for _, _, uploads in poses}) == 1, "Moving the train uploaded another mesh"
    by_actor = {}
    for actor, x, _ in poses:
        by_actor.setdefault(actor, []).append(float(x))
    assert any(max(positions) - min(positions) > 10 for positions in by_actor.values())

    frames = {}
    for name in ("train-still", "train-moving", "train-near", "train-removed"):
        with Image.open(work / "client" / "minecraft" / "bliss-frames" / f"{name}.png") as source:
            assert source.size == (1280, 720)
            frames[name] = source.convert("RGB")

    far = changed_pixels(frames["train-still"], frames["train-moving"], (390, 332, 780, 386))
    near = changed_pixels(frames["train-near"], frames["train-removed"], (280, 240, 1000, 535))
    assert far > 250, f"Too few visible changes in the distant train's route ({far} pixels)"
    assert near > 500, f"The nearby carriage should disappear from the portal on removal ({near} pixels)"
    after_removal = client.split("QA_COMMAND capture train-removed", 1)[1]
    assert "Optics Create contraption probe" not in after_removal, "A removed carriage was still drawn"

    print(f"Create moved {travel:.1f} blocks while its carriage entity was unloaded")
    print(f"Frame comparison changed {far} distant and {near} nearby pixels. Mesh uploads held at {poses[-1][2]}.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
