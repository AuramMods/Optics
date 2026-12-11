"""Summarize the full-pack portal-quality-matrix scene with counters from each profile's time window."""
import argparse
from datetime import datetime
import hashlib
import json
from pathlib import Path
import re
from statistics import median


def summarize(work):
    log = (work / "console.log").read_text()
    assert "QA client activations: 0" in (work / "focus-audit.log").read_text()
    starts = log.count("Creating pipeline for dimension")
    assert starts == 1 and "QA_COMMAND_ERROR" not in log
    counts = re.findall(r"^\[(\d\d:\d\d:\d\d)\].*Optics lighting samples shaded=(\d+) reconstructed=(\d+) held=(\d+) frames=60 gl=0$", log, re.M)
    out = {}
    for row in json.loads((work / "profiles.json").read_text()):
        data = {item["event"]: item["context"] for item in row["events"]}
        timing, gpu = data["frame_timing"], data["render_pass_timing"]
        assert gpu["fullscreenDraws"]["final"] == gpu["frames"] == 90 and gpu["gl"] == timing["gl"] == 0
        start, end = [datetime.fromisoformat(row[t]).astimezone().strftime("%H:%M:%S") for t in ("started", "finished")]
        samples = [tuple(map(int, values[1:])) for values in counts if start <= values[0] <= end]
        scene = {"frameMs": timing["frame"], "renderThreadCpuMs": timing["renderThreadCpu"],
                 "gpuWorldMs": gpu["gpu"]["world"], "gpuComposite1Ms": gpu["gpu"]["draw/composite1"],
                 "gpuComposite3Ms": gpu["gpu"]["draw/composite3"],
                 "vertexBufferDrawsPerFrame": gpu["vertexBufferDrawsPerFrame"], "mainFinals": gpu["frames"]}
        if samples:
            scene["medianPixelsPerPresentation"] = {
                key: round(median(s[i] for s in samples) / 60, 2)
                for i, key in enumerate(("shaded", "reconstructed", "held"))
            }
        frame = work / "minecraft/bliss-frames" / (row["label"] + ".png")
        if frame.exists():
            scene["frameSha256"] = hashlib.sha256(frame.read_bytes()).hexdigest()
        out[row["label"]] = scene
    for key in ("home", "occluded", "offscreen", "cold-open", "one-at-ten", "two-at-twenty", "large", "two-half-area"):
        assert key in out
    for key in ("one-at-ten", "two-at-twenty"):
        pixels = out[key]["medianPixelsPerPresentation"]
        assert pixels["shaded"] > 0 and pixels["held"] > 0, key
    return out


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("native", type=Path)
    parser.add_argument("upscaled", type=Path)
    args = parser.parse_args()
    print(json.dumps({"native": summarize(args.native), "0.85": summarize(args.upscaled)}, indent=2))
