"""Check the marker colors and traversal in a portal-volumes.txt replay at 1280x720."""

import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageStat


def coverage(frames, name):
    with Image.open(frames / (name + ".png")) as capture:
        # The scene has large, flat concrete markers. Downsampling avoids edge and TAA noise.
        pixels = capture.convert("RGB").resize((320, 180), Image.Resampling.BOX)
    lime = magenta = red = 0
    for r, g, b in pixels.getdata():
        lime += g > 80 and g > 1.2 * r and g > 1.6 * b
        magenta += r > 80 and r > 1.6 * g and b > 1.6 * g
        red += r > 40 and g < 0.35 * r and b < 0.59 * r
    return lime, magenta, red


def main(client):
    frames = client / "minecraft/bliss-frames"
    front, wall, red = coverage(frames, "house-front")
    assert front > 800 and wall > 800, "Missing destination floor or back wall through the front"
    for angle in ("house-front", "house-above", "house-corner"):
        green, _, red = coverage(frames, angle)
        assert green > 600, f"Missing destination floor through {angle}"
        assert red < 15, f"{angle} leaks the red block outside the destination surface ({red} samples)"
    inside, inside_wall, _ = coverage(frames, "house-inside")
    assert inside > front * 4 and inside_wall > wall * 4, "Missing the wraparound view from inside"
    _, notched, _ = coverage(frames, "house-notched")
    assert wall * 0.2 < notched < wall * 0.8, "Live block cutout did not remove the upper wall"
    assert coverage(frames, "house-cw90")[1] < wall * 0.1, "Retargeting left the front wall in view"
    for name in ("house-plain", "house-removed"):
        green, purple, _ = coverage(frames, name)
        assert green + purple < 30, f"Remote material showing without the portal in {name}"
    assert coverage(frames, "mirror")[1] > 500, "Missing the mirror's magenta marker"
    log = (client / "console.log").read_text()
    assert "[Server] OPTICS_FLOOR_TRAVERSAL" in log, "Player did not reach the floor portal's exit"
    assert "170 block(s), 348 face(s)" in log and "127 block(s), 282 face(s)" in log, "Unexpected live shell"
    if (frames / "house-grid-front.png").exists():
        for angle in ("front", "corner"):
            with Image.open(frames / f"house-{angle}.png") as a, Image.open(frames / f"house-grid-{angle}.png") as b:
                difference = ImageChops.difference(a.convert("RGB"), b.convert("RGB"))
                assert max(ImageStat.Stat(difference.crop((525, 284, 755, 431))).mean) > 5
                assert max(ImageStat.Stat(difference.crop((120, 100, 160, 140))).mean) < 5
        print("The face-local grid changed both hull views while the foreground remained stable.")
    print("Passed floor traversal, volume surface clipping, inside view, edit, rotation, removal and mirror.")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
