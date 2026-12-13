"""Generate and check the 17-aperture AuramBliss replay."""

import argparse
import json
from pathlib import Path
import re


def scene() -> list[str]:
    deepest = 17

    def stage(index):
        nether = index in (1, 3, 5)
        dimension = "the_nether" if nether else "overworld"
        return 8 + 192 * index, dimension, -1 if index % 2 == 0 else 1

    def server(dimension, command):
        return f"server execute in minecraft:{dimension} run {command}"

    def facing(direction):
        return "south" if direction == -1 else "north"

    lines = ["server gamemode creative @p", "server gamerule doDaylightCycle false", "server time set noon"]
    for index in range(deepest + 1):
        x, dimension, _ = stage(index)
        lines.append(server(dimension, f"forceload add {x} 8"))
    lines.append("wait 12")
    lines.append("server fill 1 80 0 15 80 15 minecraft:quartz_block")
    # The final return sees this wall behind the first portal when the next projection is omitted.
    lines.append("server fill 4 81 6 12 88 6 minecraft:lime_concrete")
    for index in (1, 3, 5):
        x, dimension, _ = stage(index)
        lines.extend([
            server(dimension, f"fill {x-7} 81 0 {x+7} 92 15 minecraft:air"),
            server(dimension, f"fill {x-7} 80 0 {x+7} 80 15 minecraft:quartz_block"),
        ])
    x, dimension, direction = stage(deepest)
    z = 8 + direction * 7
    lines.extend([
        server(dimension, f"fill {x-4} 80 {z} {x+4} 88 {z} minecraft:magenta_wool"),
        server(dimension, f"fill {x-4} 80 {z+direction} {x+4} 88 {z+direction} minecraft:sea_lantern"),
        "server tp @p 8.5 81 12.5 180 0",
    ])
    for index in range(deepest):
        x, dimension, direction = stage(index)
        tx, target, out = stage(index + 1)
        z = 8 if index == 0 else 8 + direction * 5
        lines.append(server(dimension, (
            f"optics create {x-3} 81 {z} {facing(direction)} {tx-3} 81 8 {facing(out)} "
            f"7 6 destination minecraft:{target}"
        )))
    lines.extend(["wait 50", "capture deep-chain"])
    x, dimension, _ = stage(1)
    lines.extend([
        server(dimension, f"fill {x-4} 80 11 {x+4} 88 11 minecraft:gold_block"),
        "wait 15", "capture parent-occluded",
        server(dimension, f"fill {x-4} 80 11 {x+4} 88 11 minecraft:air"),
        "wait 20",
    ])
    x, dimension, direction = stage(deepest)
    lines.extend([
        server(dimension, (
            f"optics create {x-3} 81 {8+direction*5} {facing(direction)} 5 81 14 south "
            "7 6 destination minecraft:overworld"
        )),
        "wait 25", "capture cycle",
    ])
    return lines


def verify(console, deep_capture="deep-chain", profile=None):
    from PIL import Image, ImageStat

    text = console.read_text()
    frames = console.parent / "minecraft" / "bliss-frames"

    def capture(name):
        with Image.open(frames / f"{name}.png") as frame:
            center_x, center_y = frame.width // 2, frame.height // 2
            return ImageStat.Stat(frame.convert("RGB").crop(
                (center_x - 10, center_y - 12, center_x - 4, center_y - 5)
            )).mean

    depth = [(int(depth), inactive == "true", int(error)) for depth, inactive, error in re.findall(
        r"Optics nested portal probe depth=(\d+) inactive=(true|false) gl=(\d+)", text
    )]
    assert (17, False, 0) in depth and (18, False, 0) in depth and max(d[0] for d in depth) == 18, f"Unexpected center ownership {set(depth)}"
    deep, occluded, cycle = (capture(name) for name in (deep_capture, "parent-occluded", "cycle"))
    assert (deep[0] + deep[2]) / 2 - deep[1] > 15, f"Deep marker missing: {deep}"
    assert occluded[1] > occluded[2] + 10, f"Parent wall missing: {occluded}"
    assert cycle[1] > max(cycle[0], cycle[2]) + 15, f"Missing lime wall behind the omitted projection: {cycle}"
    print(f"Verified 17 apertures, a parent depth occluder and the return view looking past the omitted 19th aperture. RGB {deep}, {occluded}, {cycle}")
    if profile:
        profiles = json.loads((console.parent / "profiles.json").read_text())
        matching = next(entry for entry in profiles if entry["label"] == profile)
        counters = next(event["context"] for event in matching["events"] if event["event"] == "render_pass_timing")
        frames = counters["frames"]
        draws = counters["fullscreenDraws"]
        assert frames >= 60 and counters["gl"] == 0, counters
        for program in ("composite1", "composite5", "composite6", "composite7", "final"):
            assert draws[program] == frames, f"Expected one {program} draw per frame: {draws}"
        assert text.count("Creating pipeline for dimension") == 1, "A shader pipeline restarted during the replay"
        print(f"Verified one lighting, TAA, bloom and final presentation pass per frame across {frames} profiled frames.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--generate", type=Path)
    group.add_argument("--verify", type=Path)
    parser.add_argument("--deep-capture", default="deep-chain", help="Name of the capture taken once the full chain was resident")
    parser.add_argument("--profile", help="Lifecycle profile label to check for single fullscreen pass execution")
    args = parser.parse_args()
    if args.generate:
        args.generate.write_text("\n".join(scene()) + "\n")
    else:
        verify(args.verify, args.deep_capture, args.profile)
