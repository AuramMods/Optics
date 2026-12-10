"""Verify the dedicated-server Create train replay with far and near portal cameras."""

import math
import re
import sys
from pathlib import Path

from PIL import Image, ImageChops


def changed_pixels(first, second, region):
    delta = ImageChops.difference(first.crop(region), second.crop(region))
    return sum(red + green + blue > 55 for red, green, blue in delta.getdata())


def changed_wheel_pixels(parked, spun, empty):
    left, top, right, bottom = (280, 232, 918, 345)
    body = ImageChops.difference(parked.crop((left, top, right, bottom)), empty.crop((left, top, right, bottom)))
    silhouette = Image.new("L", body.size)
    silhouette.putdata([255 if sum(pixel) > 55 else 0 for pixel in body.getdata()])
    body_left, _, body_right, _ = silhouette.getbbox()
    middle = left + (body_left + body_right) // 2
    counts = []
    for region in ((left, 350, middle, 426), (middle, 350, right, 426)):
        before, after, background = (image.crop(region) for image in (parked, spun, empty))
        rotation = ImageChops.difference(before, after)
        wheel = ImageChops.lighter(ImageChops.difference(before, background), ImageChops.difference(after, background))
        counts.append(sum(sum(delta) > 10 and sum(shape) > 55 for delta, shape in zip(rotation.getdata(), wheel.getdata())))
    return counts


def poses_in(trace):
    return re.findall(
        r"Optics Create contraption probe entity=([\w-]+) dimension=minecraft:overworld origin=\(([^)]+)\)"
        r".*? animated=(true|false) wheel=([-+.\deE]+) uploads=(\d+)",
        trace,
    )


def verify(work):
    server = (work / "server" / "console.log").read_text()
    client = (work / "client" / "console.log").read_text()
    anchors = re.findall(r"OPTICS_TRAIN_QA dimension=minecraft:overworld anchor=\(([-.\d]+), .*?\) live=(true|false)", server)
    assert len(anchors) > 10 and all(live == "false" for _, live in anchors)
    travel = max(float(x) for x, _ in anchors) - min(float(x) for x, _ in anchors)
    assert travel > 15.0, f"Create did not move the unloaded train far enough ({travel:.1f} blocks)"
    assert "OPTICS_TRAIN_QA removed" in server
    assert "OPTICS_TRAIN_QA spun bogeys without translating the carriage" in server
    assert "Could not bake portal bogey" not in client and "Could not read Voxy's Create" not in server

    states = [line for line in client.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 2 and all("visible=0 focused=0 gl=0" in line for line in states)
    assert "dimension=minecraft:the_nether" in states[0] and "dimension=minecraft:overworld" in states[1]
    assert "AuramBliss QA disabled AppKit activation" in client and "No Output" in client

    motion = client.split("QA_COMMAND capture train-still", 1)[1].split("QA_COMMAND capture train-moving", 1)[0]
    poses = poses_in(motion)
    assert len(poses) > 3 and len({pose[-1] for pose in poses}) == 1, "Moving the train uploaded another mesh"
    by_actor = {}
    angles = {}
    for actor, origin, animated, angle, _ in poses:
        by_actor.setdefault(actor, []).append(float(origin.split(",")[0]))
        if animated == "true":
            angles.setdefault(actor, []).append(float(angle))
    assert any(max(positions) - min(positions) > 10 for positions in by_actor.values())
    assert len(angles) == 2 and all(max(values) - min(values) > 360 for values in angles.values())

    before = poses_in(client.split("QA_COMMAND snapshot")[-1].split("QA_COMMAND capture train-near", 1)[0])
    after = poses_in(client.split("QA_COMMAND capture train-near", 1)[1].split("QA_COMMAND capture train-spun", 1)[0])
    parked = {actor: (origin, float(angle), uploads) for actor, origin, animated, angle, uploads in before
              if animated == "true"}
    spun = {actor: (origin, float(angle), uploads) for actor, origin, animated, angle, uploads in after
            if animated == "true"}
    assert parked.keys() == spun.keys() == angles.keys()
    spins = []
    for actor, (origin, angle, uploads) in parked.items():
        final_origin, final_angle, final_uploads = spun[actor]
        assert origin == final_origin and uploads == final_uploads, "Parked spin changed origin or uploaded a mesh"
        spins.append(angle - final_angle)
    for measured, radius in zip(sorted(spins), (12.5 / 16, 6.5 / 16)):
        assert math.isclose(measured, 360 * 0.32 / (math.tau * radius), abs_tol=0.1), spins

    frames = {}
    for name in ("train-still", "train-moving", "train-near", "train-spun", "train-removed"):
        with Image.open(work / "client" / "minecraft" / "bliss-frames" / f"{name}.png") as source:
            assert source.size == (1280, 720)
            frames[name] = source.convert("RGB")

    far = changed_pixels(frames["train-still"], frames["train-moving"], (390, 332, 780, 386))
    near = changed_pixels(frames["train-spun"], frames["train-removed"], (280, 240, 1000, 535))
    wheels = changed_wheel_pixels(frames["train-near"], frames["train-spun"], frames["train-removed"])
    assert far > 250, f"Too few visible changes in the distant train's route ({far} pixels)"
    assert near > 500, f"The nearby carriage should disappear from the portal on removal ({near} pixels)"
    assert min(wheels) > 15, f"Too few changes in the two parked bogeys ({wheels} pixels)"
    after_removal = client.split("QA_COMMAND capture train-removed", 1)[1]
    assert "Optics Create contraption probe" not in after_removal, "A removed carriage was still drawn"

    print(f"Create moved {travel:.1f} blocks while its carriage entity was unloaded")
    print(f"Parked bogeys spun {min(spins):.1f}° and {max(spins):.1f}°, changing {wheels[0]} and {wheels[1]} pixels.")
    print(f"Frame comparison changed {far} distant and {near} nearby pixels. Mesh uploads held at {poses[-1][-1]}.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
