"""Check the actual Minecraft feedback from a disposable workshop replay."""
import argparse
import re
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("scene", choices=("carry", "link", "mirrors"))
parser.add_argument("work", type=Path)
args = parser.parse_args()
log = (args.work / "console.log").read_text()
assert "QA client activations: 0" in (args.work / "focus-audit.log").read_text()
if args.scene == "carry":
    poses = re.findall(r"^OPTICS_WORKSHOP_QA Sundial MIRROR CUBIC markers=20 peer=null dimension=(\S+) center=(\([^\n]+?\)) rotation=(\([^\n]+?\))", log, re.M)
    assert len(poses) == 4, poses
    assert [p[0] for p in poses] == ["minecraft:overworld"] * 2 + ["minecraft:the_nether"] * 2, poses
    assert poses[0][1] != poses[1][1] and poses[0][2] != poses[1][2], poses
    assert poses[2] == poses[3], poses
    for action in ("wheel", "left"):
        assert f"OPTICS_WORKSHOP_INPUT {action} consumed=true" in log
elif args.scene == "link":
    for name in ("Atrium", "Gallery"):
        assert re.search(rf"^OPTICS_WORKSHOP_QA {name} PORTAL CUBIC markers=20 peer=[0-9a-f-]{{36}}", log, re.M)
    assert re.search(r"minecraft/MinecraftServer\]: .*\[Server\] OPTICS_WORKSHOP_CROSSED$", log, re.M)
else:
    from PIL import Image
    for name,shape in [("Corner","CUBIC"),("Curved","PARABOLIC")]:
        assert f"OPTICS_WORKSHOP_QA {name} MIRROR {shape} markers=64" in log
    for frame, colors in [("cube-corner","og"),("cube-east","gg"),("cube-south","oo"),("curved","og")]:
        with Image.open(args.work / "minecraft/bliss-frames" / (frame+".png")) as im:
            for x, color in zip([0.46,0.54],colors):
                r,g,b = im.convert("RGB").getpixel((int(im.width*x),int(im.height*.4)))
                assert (r > 2*g and g > b) if color == "o" else (g > 2*r and r > b), (frame,x,r,g,b)
print(f"Verified workshop {args.scene} in {args.work}")
