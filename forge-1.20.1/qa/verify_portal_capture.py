"""Check opaque destination sample reduction and the two wall materials at fixed coverage."""

import re
from pathlib import Path
from statistics import median
import sys

from PIL import Image, ImageStat


def verify(work):
    log = (work / "console.log").read_text()
    frame_dir = work / "minecraft/bliss-frames"
    counts = {}
    baseline = None
    for label, scale, enabled in (("native", "1.0", "false"), ("three-quarters", "0.75", "true"),
                                  ("half", "0.5", "true"), ("direct-again", "1.0", "false")):
        phase, separator, log = log.partition("QA_COMMAND capture crop-" + label + " |")
        assert separator, label
        passes = re.findall(r"Optics opaque samples path=\S+ coverage=([\d.]+) density=" + re.escape(scale)
                            + " captured=" + enabled + r" passed=(\d+) draws=(\d+)", phase)
        # Switching style and teleporting are independent server operations. Compare the same settled aperture.
        area = float(passes[-1][0])
        if baseline is None:
            baseline = area
        assert abs(area - baseline) < 1e-6, (label, area, baseline)
        samples = [int(n) for a, n, draws in passes if abs(float(a) - area) < 1e-6 and int(draws) > 0]
        assert len(samples) >= 2 and min(samples) > 0, (label, samples)
        counts[label] = median(samples)
        with Image.open(frame_dir / f"crop-{label}.png") as image:
            def patch(x):
                return ImageStat.Stat(image.convert("RGB").crop((x-3, 357, x+4, 364))).mean
            gold, magenta = patch(640), patch(605)
            assert gold[0] > 60 and gold[1] > 2 * gold[2], (label, gold)
            assert magenta[2] > 60 and magenta[0] > 2 * magenta[1], (label, magenta)
    assert counts["three-quarters"] < .7 * counts["native"]
    assert counts["half"] < .35 * counts["native"]
    assert abs(counts["direct-again"] / counts["native"] - 1) < .1
    print(f"Opaque samples passing depth at {baseline:.2%} geometric coverage: {counts}")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
