"""Verify remote dyed wool, worn armor, movement and despawn in the sealed Nether room."""
from pathlib import Path
import sys

from PIL import Image


def markers(directory, label, empty):
    with Image.open(directory / f"living-{label}.png") as capture:
        assert capture.size == (1280, 720)
        pixels = capture.convert("RGB").crop((440, 330, 800, 480))
        wool = []
        armor = 0
        for i, (r, g, b) in enumerate(pixels.getdata()):
            if r > 40 and r > 1.7 * max(g, b):
                wool.append(i % pixels.width)
            # The diamond helmet sits above the room horizon. Both warm and cool shader
            # profiles must add a turquoise surface relative to the identical empty room.
            x, y = i % pixels.width, i // pixels.width
            if 142 <= x < 174 and 26 <= y < 46 and g > empty.getpixel((x, y))[1] + 28 and g > r * 1.2:
                armor += 1
    return len(wool), sum(wool) / max(1, len(wool)), armor


def verify(work):
    frames = work / "minecraft/bliss-frames"
    with Image.open(frames / "living-empty.png") as capture:
        empty = capture.convert("RGB").crop((440, 330, 800, 480))
    phases = {name: markers(frames, name, empty) for name in ("empty", "cropped", "native", "moved", "removed")}
    for name in ("empty", "removed"):
        assert phases[name][0] < 40 and phases[name][2] < 20, (name, phases)
    for name in ("cropped", "native", "moved"):
        assert phases[name][0] > 500 and phases[name][2] > 30, (name, phases)
    assert abs(phases["native"][1] - phases["cropped"][1]) < 6, phases
    assert phases["native"][1] - phases["moved"][1] > 50, phases
    print("Remote wool pixels, local x centroid, armor pixels:", phases)


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
