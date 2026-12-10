"""Check Nether section delivery, block edit propagation and release."""

import re
import sys
from pathlib import Path


def verify(log):
    pattern = r"Received portal section Key\[dimension=minecraft:the_nether, section=(-?\d+)\] revision (\d+)"
    before, after = log.split("Changed the block at 3, 74, 1", 1)
    initial = re.findall(pattern, before)
    changes = re.findall(pattern, after)
    released = re.findall(r"Released portal section Key\[dimension=minecraft:the_nether, section=(-?\d+)\]", log)
    keys = {key for key, _ in initial}
    old_revision = max((int(revision) for key, revision in initial if key == "4"), default=0)
    new_revision = max((int(revision) for key, revision in changes if key == "4"), default=0)
    if "Received 1 portal views in minecraft:overworld" not in log or len(keys) != 27:
        raise AssertionError("The Overworld client did not receive the destination's 27 Nether sections")
    if old_revision == 0 or new_revision <= old_revision:
        raise AssertionError(f"The edited Nether section did not receive a newer revision: {old_revision}, {new_revision}")
    if len(changes) >= len(keys):
        raise AssertionError("Unchanged sections were repeatedly sent")
    if keys != set(released):
        raise AssertionError("Looking away did not release the destination sections")
    print(f"Passed: {len(keys)} Nether sections, edited section revisions {old_revision} and {new_revision}, all released.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]).read_text())
