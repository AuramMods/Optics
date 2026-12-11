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
    log = (work / "console.log").read_text()
    assert "OPTICS_QA_FIXTURE SMOOTH_VOLUMETRIC_MIRROR_BENT objects=1" in log
    assert any("visible=0 focused=0 gl=0" in row for row in log.splitlines() if row.startswith("QA_STATE "))
    assert "QA client activations: 0" in (work / "focus-audit.log").read_text()
    print(f"Bent silhouettes: {len(voxel)} / {len(smooth)} green pixels. "
          f"Dust pixels unobstructed / behind / in front: {clear} / {behind} / {front}.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
