"""Check the GPU mask readback in an AuramBliss aperture replay log."""

import re
import sys
from pathlib import Path


def verify(log):
    before_wall, rest = log.split("QA_COMMAND server fill -2 81 3 2 86 3 minecraft:stone", 1)
    behind_wall, after_wall = rest.split("QA_COMMAND server fill -2 81 3 2 86 3 minecraft:air", 1)

    def samples(phase):
        return [(int(covered), int(checksum), int(error)) for covered, checksum, error in re.findall(
            r"Optics aperture probe candidates=1 covered=(\d+) hash=(-?\d+) gl=(\d+)", phase)]

    opened = samples(before_wall)
    occluded = samples(behind_wall)
    revealed = samples(after_wall)
    if not opened or len({checksum for covered, checksum, _ in opened if covered > 0}) < 3:
        raise AssertionError("Expected several distinct nonempty masks before the wall")
    if len(occluded) < 3 or any(covered != 0 for covered, _, _ in occluded[-3:]):
        raise AssertionError("The foreground wall did not fully occlude the mask")
    if not any(covered > 0 for covered, _, _ in revealed):
        raise AssertionError("Removing the wall did not reveal the aperture")
    if any(error for _, _, error in opened + occluded + revealed):
        raise AssertionError("The GPU readback recorded an OpenGL error")
    print(f"Passed: {len(opened)} open, {len(occluded)} occluded, and {len(revealed)} revealed samples.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]).read_text())
