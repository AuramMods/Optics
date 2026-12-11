"""Print the nested display fixture or compare the stripe wall with and without the outer grid."""
import sys
from pathlib import Path

from PIL import Image

if sys.argv[1:] == ["--scene"]:
    setup = Path(__file__).with_name("portal-nested-cadence.txt").read_text().split("wait 19\n")[0]
    print(setup.rstrip())
    print("""server execute in minecraft:overworld run fill 390 81 2 390 91 2 minecraft:red_concrete
server execute in minecraft:overworld run fill 393 81 2 393 91 2 minecraft:blue_concrete
wait 19
capture nested-clear
server execute in minecraft:overworld positioned 3 81 8 run optics style nearest grid 14 12
server execute in minecraft:overworld positioned 3 81 8 run optics style nearest filter nearest
wait 12
capture nested-grid
snapshot""")
else:
    frames = Path(sys.argv[1]) / "minecraft/bliss-frames"
    for name in ("clear", "grid"):
        with Image.open(frames / f"nested-{name}.png") as capture:
            assert capture.size == (1280, 720)
            image = capture.convert("RGB")
            for y in (265, 300, 342):
                edges = []
                for x in range(530, 750):
                    left = image.getpixel((x - 1, y))
                    right = image.getpixel((x, y))
                    if max(abs(a - b) for a, b in zip(left, right)) > 18:
                        edges.append(x)
                if name == "clear":
                    assert len(edges) > 15, (name, y, edges)
                else:
                    # The 14-column outer display spans 704 pixels and is centered on X=640.
                    expected = [539, 590, 640, 690, 741]
                    assert len(edges) == len(expected) and all(
                        abs(actual - target) <= 2 for actual, target in zip(edges, expected)
                    ), (name, y, edges)
    print("The inner wall resolves on the outer display's 50-pixel pitch at three scanlines.")
