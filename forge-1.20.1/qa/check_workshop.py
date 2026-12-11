"""Check the actual Minecraft feedback from a disposable workshop replay."""
import argparse
import re
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("scene", choices=("carry", "link", "mirrors", "viewer", "shapes"))
parser.add_argument("work", type=Path)
args = parser.parse_args()
log = (args.work / "console.log").read_text()
assert "QA client activations: 0" in (args.work / "focus-audit.log").read_text()
if args.scene == "carry":
    poses = re.findall(r"^OPTICS_WORKSHOP_QA Sundial MIRROR CUBIC markers=20 peer=null dimension=(\S+) center=(\([^\n]+?\)) rotation=(\([^\n]+?\))", log, re.M)
    while len(poses)>4 and poses[-1]==poses[-2]: poses.pop()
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
elif args.scene == "mirrors":
    from PIL import Image
    for name,shape in [("Corner","CUBIC"),("Curved","PARABOLIC")]:
        assert f"OPTICS_WORKSHOP_QA {name} MIRROR {shape} markers=64" in log
    for frame, colors in [("cube-corner","og"),("cube-east","gg"),("cube-south","oo"),("curved","og")]:
        with Image.open(args.work / "minecraft/bliss-frames" / (frame+".png")) as im:
            for x, color in zip([0.46,0.54],colors):
                r,g,b = im.convert("RGB").getpixel((int(im.width*x),int(im.height*.4)))
                assert (r > 2*g and g > b) if color == "o" else (g > 2*r and r > b), (frame,x,r,g,b)
elif args.scene == "viewer":
    from PIL import Image
    ids = re.findall(r"^OPTICS_CAMERA_SELECTED (.*)$",log,re.M)
    assert len(ids)>=2 and ids[0]==ids[1], ids
    views = re.findall(r"^OPTICS_WORKSHOP_QA Lookout .* camera=(.*)$",log,re.M)
    assert "x=48, y=103, z=17" in views[0] and "pitch=-8.0" in views[1] and views[2]=="null", views
    for frame,x in [("viewer-front",.5),("viewer-back",.5),("viewer-offset",.338),("viewer-aimed",.5)]:
        im=Image.open(args.work/"minecraft/bliss-frames"/(frame+".png")).convert("RGB")
        r,g,b=im.getpixel((int(x*im.width),int(.35*im.height)))
        assert (b>r and g>r*2) if frame=="viewer-aimed" else (b>g*2 and r>g), (frame,r,g,b)
else:
    from PIL import Image
    for shape in ("cubic","parabolic","volumetric"):
        for kind in ("mirror","viewer","portal"):
            key=shape+"_"+kind
            assert "OPTICS_QA_FIXTURE "+key.upper()+" objects=" in log
            with Image.open(args.work/"minecraft/bliss-frames"/(key+".png")) as im:
                r,g,b=im.convert("RGB").getpixel((int(im.width*.37),int(im.height*.4)))
                assert (r>1.5*g and r>2*b) if kind=="mirror" else (g>1.5*r and g>2*b), (key,r,g,b)
                if shape=="volumetric":
                    r,g,b=im.convert("RGB").getpixel((int(im.width*.5),int(im.height*.32)))
                    assert b>r and b>=g,(key,"support gap",r,g,b)
print(f"Verified workshop {args.scene} in {args.work}")
