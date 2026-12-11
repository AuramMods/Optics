"""Compare the cutout to the full rendered aperture, including its orientation and stepped edge."""

from pathlib import Path
import sys

from PIL import Image, ImageChops, ImageDraw


def verify(work):
    frames = work / "minecraft/bliss-frames"

    def mask(name):
        with Image.open(frames / f"outline-{name}.png") as image:
            r, g, b = image.convert("RGB").split()
            return ImageChops.subtract(r, ImageChops.lighter(g, b)).point(lambda excess: 255 if excess > 65 else 0)

    full = mask("full")
    w, h = full.size
    assert full.getpixel((w//2, h//2)) == 255, "Missing red entrance"
    ImageDraw.floodfill(full, (w//2, h//2), 127)
    left, top, right, bottom = full.point(lambda v: 255 if v == 127 else 0).getbbox()
    def samples(image, columns, rows):
        return [image.getpixel((int(left+(x+.5)*(right-left)/columns), int(top+(y+.5)*(bottom-top)/rows))) != 0
                for y in range(rows) for x in range(columns)]
    assert samples(mask("bits"), 4, 4) == [c == "1" for c in "1001011001101001"]
    asset = Path(__file__).resolve().parents[1] / "src/main/resources/assets/optics_portals/textures/portal_masks/diamond_ore.png"
    with Image.open(asset) as ore:
        expected = [a >= 128 for a in ore.getchannel("A").getdata()]
    observed = samples(mask("ore"), 16, 16)
    assert sum(a != b for a, b in zip(observed, expected)) <= 4, (sum(observed), sum(expected))
    assert not any(samples(mask("missing"), 16, 16))
    region = (left, top, right, bottom)
    circle, steps, smooth = (mask(name).crop(region) for name in ("circle", "steps", "smooth"))
    def changed(a, b):
        return ImageChops.difference(a, b).histogram()[255] / (a.width * a.height)
    assert changed(circle, steps) > .04
    assert changed(circle, smooth) < .025
    print("Verified bit-grid and ore-mask pixels, missing-mask closure, and independent stepped circle.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
