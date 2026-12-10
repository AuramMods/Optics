"""Verify that AuramCore updates a viewed Overworld region while the observer is in the Nether."""

import re
import sys
from pathlib import Path

from PIL import Image, ImageStat


def verify(work):
    client = work / "client"
    console = (client / "console.log").read_text()
    states = [line for line in console.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 2 and all("dimension=minecraft:the_nether" in line and "visible=0 focused=0 gl=0" in line
                                   for line in states)
    assert "OpenAL initialized on device No Output" in console
    assert "QA client activations: 0" in (work / "foreground.log").read_text()
    assert console.count("Weather modifier centered at chunk 10, 0 with radius 2 for 300 seconds.") == 2

    debug = (client / "minecraft" / "logs" / "debug.log").read_text()
    destination = re.findall(r"Portal environment ([\w-]+) dimension=minecraft:overworld .* rain=([\d.]+)", debug)
    assert len({target for target, _ in destination}) == 1, "The two captures must use the same linked destination"
    rain = [float(intensity) for _, intensity in destination]
    assert len(rain) >= 12 and min(rain) < 0.05 and max(rain[-5:]) > 0.85, rain

    def floor(label):
        path = client / "minecraft" / "bliss-frames" / f"remote-weather-{label}.png"
        with Image.open(path) as frame:
            assert frame.size == (1280, 720)
            return ImageStat.Stat(frame.convert("RGB").crop((500, 460, 780, 520))).mean

    clear, storm = floor("clear"), floor("storm")
    assert clear[0] > storm[0] + 35 and clear[1] > storm[1] + 25, (clear, storm)
    print(f"Remote rain rose to {max(rain):.3f} and lowered the floor's red channel by {clear[0] - storm[0]:.1f}/255.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
