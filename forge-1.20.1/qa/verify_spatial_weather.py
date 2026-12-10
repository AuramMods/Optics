"""Verify opposite rain-related brightness changes within one Overworld aperture."""

import sys
from pathlib import Path

from PIL import Image, ImageStat


def verify(work):
    client = work / "client"
    console = (client / "console.log").read_text()
    states = [line for line in console.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 2 and all(
        "dimension=minecraft:the_nether" in state and "visible=0 focused=0 gl=0" in state
        for state in states
    ), states
    assert "OpenAL initialized on device No Output" in console
    assert "QA client activations: 0" in (client / "focus-audit.log").read_text()
    for x in (8, 11):
        assert console.count(f"Weather modifier centered at chunk {x}, 1 with radius 1") == 2

    frames = []
    for side in ("west", "east"):
        path = client / "minecraft" / "bliss-frames" / f"spatial-{side}-wet.png"
        with Image.open(path) as frame:
            assert frame.size == (1280, 720), frame.size
            frames.append(frame.convert("L"))

    def change(bounds):
        return ImageStat.Stat(frames[0].crop(bounds)).mean[0] - ImageStat.Stat(frames[1].crop(bounds)).mean[0]

    left = change((260, 407, 305, 444))
    right = change((978, 407, 1035, 444))
    outside = change((58, 551, 134, 617))
    assert left > 10 and right < -10 and abs(outside) < 3, (left, right, outside)
    print(f"Swapping the destination rain changed floor brightness by {left:+.1f}/255 and "
          f"{right:+.1f}/255 on the two sides of the aperture.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
