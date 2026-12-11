"""Check presentation pacing and a visible destination edit while an entrance is holding its image."""
import re
import sys
from pathlib import Path

from PIL import Image, ImageStat


def verify(work):
    text = (work / "console.log").read_text()
    counters = re.compile(r"Optics frame cache presentations=(\d+) refreshed=(\d+) held=(\d+) bytes=(\d+)")
    for label in ("surface-half", "depth-half"):
        phase = text.split("QA_COMMAND capture " + label + " |")[0].rsplit("QA_COMMAND server execute", 1)[-1]
        rows = [tuple(map(int, match)) for match in counters.findall(phase)]
        assert len(rows) >= 2, (label, rows)
        p, r, h = [rows[-1][i] - rows[0][i] for i in range(3)]
        assert abs(r - p / 2) <= 2 and abs(h - p / 2) <= 2, (label, p, r, h)
        print(label, p, "presentations,", r, "refreshes,", h, "holds")
    for label in ("live-display", "surface-half", "depth-half", "wall-before", "wall-held", "wall-refreshed", "wall-live"):
        with Image.open(work / "minecraft/bliss-frames" / (label + ".png")) as frame:
            red, green, blue = ImageStat.Stat(frame.convert("RGB").crop((602, 357, 609, 364))).mean
        if label in ("wall-refreshed", "wall-live"):
            assert green > 1.3 * red and green > 1.3 * blue, (label, red, green, blue)
        else:
            assert red > 1.4 * green and blue > 1.4 * green, (label, red, green, blue)
    print("Both hold modes retained destination color. The edited wall appeared on refresh.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
