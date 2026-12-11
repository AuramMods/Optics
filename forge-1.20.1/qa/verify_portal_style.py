"""Verify per-source tint, inheritance and reset from the rendered destination wall."""

import sys
from pathlib import Path

from PIL import Image, ImageStat


def sample(frames, label):
    with Image.open(frames / f"{label}.png") as image:
        w, h = image.size
        box = (w * 49 // 100, h * 49 // 100, w * 51 // 100, h * 51 // 100)
        return ImageStat.Stat(image.convert("RGB").crop(box)).mean


def verify_style(work):
    frames = work / "minecraft/bliss-frames"
    neutral = sample(frames, "style-neutral")
    assert min(neutral) > 40, f"Missing lit destination wall: {neutral}"
    for name in ("opposite", "restored"):
        colors = sample(frames, "style-" + name)
        assert max(abs(a - b) for a, b in zip(neutral, colors)) < 15, (name, neutral, colors)
    for name, dominant in (("red", 0), ("override", 0), ("inherited", 1)):
        colors = sample(frames, "style-" + name)
        assert colors[dominant] > 60, (name, colors)
        assert all(colors[dominant] > 2 * value for i, value in enumerate(colors) if i != dominant), (name, colors)
    print("Verified endpoint tint, opposite-end independence, default inheritance and visual reset.")


def verify_editor(work):
    frames = work / "minecraft/bliss-frames"
    neutral = sample(frames, "editor-neutral")
    canceled = sample(frames, "editor-cancel")
    assert min(neutral) > 40, neutral
    assert max(abs(a - b) for a, b in zip(neutral, canceled)) < 15, (neutral, canceled)
    for label, channel in (("preview", 0), ("applied", 2), ("after-conflict", 1)):
        color = sample(frames, "editor-" + label)
        assert color[channel] > 60 and all(color[channel] > 2 * value for i, value in enumerate(color) if i != channel), (label, color)
    log = (work / "console.log").read_text()
    assert "OPTICS_EDITOR_QA press Reload server values" in log
    assert log.count("OPTICS_EDITOR_QA press Apply") == 2
    print("Verified GUI preview/cancel, apply during a power ramp, and rejection of a stale base edit.")


if __name__ == "__main__":
    work = Path(sys.argv[1])
    if (work / "minecraft/bliss-frames/editor-neutral.png").exists():
        verify_editor(work)
    else:
        verify_style(work)
