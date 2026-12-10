"""Check that a bidirectional portal selects the destination sky in each direction."""

import sys
from pathlib import Path

from PIL import Image, ImageStat


def verify(work):
    trace = (work / "client" / "console.log").read_text()
    states = [line for line in trace.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 2 and all("visible=0 focused=0 gl=0" in state for state in states)
    assert "dimension=minecraft:overworld" in states[0]
    assert "dimension=midnight:the_midnight" in states[1]
    assert "OpenAL initialized on device No Output" in trace
    assert "QA client activations: 0" in (work / "foreground.log").read_text()

    def sample(name, bounds):
        frames = work / "client" / "minecraft" / "bliss-frames"
        with Image.open(frames / f"{name}.png") as frame:
            assert frame.size == (1280, 720)
            return ImageStat.Stat(frame.convert("RGB").crop(bounds)).mean

    aperture = (605, 200, 680, 280)
    local_sky = (250, 200, 340, 280)
    from_overworld = sample("midnight-portal", aperture)
    from_midnight = sample("midnight-direct", aperture)
    midnight_sky = sample("midnight-direct", local_sky)
    overworld_sky = sample("midnight-portal", local_sky)
    for red, green, blue in (from_overworld, midnight_sky):
        assert red > green + 12 and blue > red + 15, f"Expected the purple Midnight sky, got {(red, green, blue)}"
    for red, green, blue in (from_midnight, overworld_sky):
        assert green > red + 7 and blue > green + 7, f"Expected the blue Overworld sky, got {(red, green, blue)}"
    print("Verified both portal directions with the Overworld and Midnight skies isolated to their own pixels.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
