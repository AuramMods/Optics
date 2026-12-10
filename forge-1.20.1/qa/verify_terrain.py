"""Check a hidden-client terrain replay and its final-frame captures."""

import re
import sys
from pathlib import Path


def verify(console):
    log = console.read_text()
    assert log.count("Linked portal ") == 2, "Expected two linked pairs"
    assert log.count("Removed linked portal ") == 1, "Expected the same-dimension pair to be removed"
    assert "No portal found." not in log and "Invalid UUID" not in log, "An operator command failed"

    markers = [
        "server execute as @p at @s run optics edge plain",
        "server fill -1 82 3 1 82 3 minecraft:oak_fence",
        "server fill -2 81 3 2 87 3 minecraft:stone",
        "server fill -2 81 3 2 87 3 minecraft:air",
        "server execute as @p at @s run optics remove",
        "server optics create -1 81 0 south 3 74 0 north 3 4 destination minecraft:the_nether",
    ]
    phases = []
    for marker in markers:
        phase, log = log.split(f"QA_COMMAND {marker} |", 1)
        phases.append(phase)
    _, opened, fence, hidden, edited, _ = phases

    def coverage(phase):
        values = re.findall(r"Optics aperture probe candidates=1 covered=(\d+) hash=-?\d+ gl=(\d+)", phase)
        assert values and all(error == "0" for _, error in values), "Missing mask samples or OpenGL error"
        return [int(pixel_count) for pixel_count, _ in values]

    def terrain(phase):
        values = re.findall(
            r"Optics terrain probe draws=(\d+) passingApertures=(\d+) uploads=(\d+) bytes=\d+ depth=([\d.]+) gl=(\d+)",
            phase,
        )
        assert values and all(error == "0" for _, _, _, _, error in values), "Missing terrain samples or OpenGL error"
        return [(int(draws), int(passing), int(uploads), float(depth)) for draws, passing, uploads, depth, _ in values]

    open_pixels, fence_pixels, hidden_pixels, cross_pixels = [
        coverage(phase)[-3:] for phase in (opened, fence, hidden, log)
    ]
    assert min(open_pixels) > 0, "The open aperture covered no pixels"
    assert 0 < max(fence_pixels) < min(open_pixels), "The fence should occlude part of the aperture"
    assert not any(hidden_pixels), "The wall should occlude the whole aperture"
    assert min(cross_pixels) > 0, "The cross-dimension aperture covered no pixels"

    warm = terrain(opened)[-4:]
    assert len(warm) == 4 and len({uploads for _, _, uploads, _ in warm}) == 1, "Static geometry uploaded again"
    assert all(draws > 0 and passing == 1 and 0 < depth < 1 for draws, passing, _, depth in warm)
    assert all(passing == 0 for _, passing, _, _ in terrain(hidden)[-3:]), "The hidden aperture passed visibility"
    edit_uploads = terrain(edited)[-1][2]
    assert edit_uploads > warm[-1][2], "The remote edit did not update a mesh"
    assert all(draws > 0 and passing == 1 and 0 < depth < 1 for draws, passing, _, depth in terrain(log)[-3:])

    captures = console.parent / "minecraft" / "bliss-frames"
    for name in ("before", "same-dimension", "fence", "occluded", "edited", "cross-dimension", "glass-behind", "glass-front"):
        assert (captures / f"{name}.png").is_file(), f"Missing capture {name}"
    print(f"Covered samples: open {open_pixels}, fence {fence_pixels}, hidden {hidden_pixels}, Nether {cross_pixels}")
    print(f"Mesh uploads: {warm[-1][2]} after opening, unchanged while static, {edit_uploads} after edit")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
