"""Compare the face overlay with the host's actual rendered ore, stone and missing-mask reference."""
from pathlib import Path
import sys

from PIL import Image, ImageChops, ImageStat


def frame(work, name):
    with Image.open(work / "minecraft/bliss-frames" / ("host-" + name + ".png")) as image:
        return image.convert("RGB")


def mean_delta(a, b, region):
    return ImageStat.Stat(ImageChops.difference(a.crop(region), b.crop(region))).mean


def wall_test(work):
    original = frame(work, "original")
    flecks = frame(work, "flecks")
    region = (586, 309, 693, 411)
    ore = stone = ore_through = stone_through = 0
    for direct, shown in zip(original.crop(region).getdata(), flecks.crop(region).getdata()):
        r, g, b = direct
        purple = min(shown[0], shown[2]) - shown[1] > 32
        if g - r > 29 and b - r > 12:
            ore += 1
            ore_through += purple
        if max(direct) - min(direct) < 13:
            stone += 1
            stone_through += purple
    assert ore > 800 and stone > 2000
    assert ore_through / ore > 0.88 and stone_through / stone < 0.04, (ore_through, ore, stone_through, stone)
    assert max(mean_delta(original, frame(work, "no-mask"), region)) < 4
    assert max(mean_delta(frame(work, "replaced"), frame(work, "replaced-reference"), region)) < 5
    checker = frame(work, "checker")
    blocked = frame(work, "blocked")
    for x, y, selected in ((605, 325, True), (674, 325, False), (605, 390, False), (674, 390, True)):
        r, g, b = checker.getpixel((x, y))
        assert (min(r, b) - g > 32) == selected, (x, y, r, g, b)
        r, g, b = blocked.getpixel((x, y))
        assert min(r, b) - g < 12
    return ore_through / ore, stone_through / stone


if __name__ == "__main__":
    work = Path(sys.argv[1])
    print("Fraction showing the remote wall among diamond and stone samples:", wall_test(work))
    region = (586, 309, 693, 411)
    top = frame(work, "top-original")
    mirror = frame(work, "top-mirror")
    material = list(zip(top.crop(region).getdata(), mirror.crop(region).getdata()))
    gems = [shown for (r, g, b), shown in material if g-r > 29 and b-r > 12]
    reflected = sum(min(r, b)-g > 15 for r, g, b in gems)
    assert len(gems) > 800 and reflected > 0.4 * len(gems), (reflected, len(gems))
    assert max(mean_delta(top, frame(work, "top-missing"), region)) < 5
    if len(sys.argv) > 2:
        editor = Path(sys.argv[2])
        sample = (605, 340, 660, 375)
        original = frame(editor, "original")
        for phase in ("editor-preview", "editor-applied"):
            assert mean_delta(original, frame(editor, phase), sample)[1] > 30
        assert max(mean_delta(original, frame(editor, "editor-cancel"), sample)) < 5
        assert "view-only south face of minecraft:diamond_ore" in (editor / "console.log").read_text()
