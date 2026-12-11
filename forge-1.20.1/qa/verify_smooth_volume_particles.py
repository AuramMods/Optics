"""Check the visible silhouette and depth controls in smooth-volume-particles.txt."""
from pathlib import Path
import sys

from PIL import Image


def verify(work):
    frames = work / "minecraft/bliss-frames"

    def region(name):
        with Image.open(frames / f"{name}.png") as im:
            w, h = im.size
            return im.convert("RGB").crop((int(.3*w), int(.15*h), int(.69*w), int(.75*h)))

    def silhouette(name):
        im = region(name)
        return {i for i, (r, g, b) in enumerate(im.getdata()) if g > r + 22 and g > b + 25}

    voxel = silhouette("bent-voxel")
    smooth = silhouette("bent-smooth")
    assert len(voxel) > 2500 and .50 < len(smooth) / len(voxel) < 1.1, (len(voxel), len(smooth))
    assert len(voxel ^ smooth) > .04 * len(voxel), "The two silhouettes should visibly differ"

    def magenta(name):
        return sum(r > g + 28 and b > g + 24 for r, g, b in region(name).getdata())

    clear, behind, front = map(magenta, ("particles-unobstructed", "particles-behind", "particles-front"))
    assert clear > 300 and front > 500 and behind < clear * .02, (clear, behind, front)
    def debris(name):
        with Image.open(frames / f"block-{name}.png") as im:
            w, h = im.size
            # Include airborne and resting chips inside the opening; the floor continues below its rim.
            crop = im.convert("RGB").crop((int(.43*w), int(.39*h), int(.57*w), int(.63*h)))
            return sum(r > g + 20 and b > g + 14 for r, g, b in crop.getdata())

    chips = list(map(debris, ("unobstructed", "behind", "front")))
    assert chips[0] > 50 and chips[2] > 50 and chips[1] < chips[0] * .02, chips
    log = (work / "console.log").read_text()
    assert "Portal edge set to wispy" in log and (frames / "width-100.png").is_file()
    assert "OPTICS_QA_FIXTURE SMOOTH_VOLUMETRIC_MIRROR_BENT objects=1" in log
    assert any("visible=0 focused=0 gl=0" in row for row in log.splitlines() if row.startswith("QA_STATE "))
    assert "QA client activations: 0" in (work / "focus-audit.log").read_text()
    print(f"Bent silhouettes: {len(voxel)} / {len(smooth)} green pixels. "
          f"Dust pixels unobstructed / behind / in front: {clear} / {behind} / {front}. "
          f"Block debris pixels: {chips[0]} / {chips[1]} / {chips[2]}.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
