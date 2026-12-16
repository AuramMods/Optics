"""Check the actual Minecraft feedback from a disposable workshop replay."""
import argparse
import re
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("scene", choices=("carry", "link", "mirrors", "viewer", "shapes", "style", "travel", "ridge", "editor", "disconnected"))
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
elif args.scene == "editor":
    for action in ("press Cubic", "press Parabolic", "press Cancel", "name Atrium", "press Appearance…", "tint ff8800", "press Apply", "press Create"):
        assert f"OPTICS_EDITOR_QA {action}" in log
    for marker in ("CANCEL_PRESERVED", "CONVERSION_OK"):
        assert re.search(rf"\[minecraft/MinecraftServer\]: .*\[Server\] OPTICS_WORKSHOP_{marker}$", log, re.M), marker
    assert "OPTICS_WORKSHOP_QA Atrium PORTAL CUBIC markers=6" in log
    from PIL import Image
    for frame in ("cubic", "parabolic", "volume", "controls"):
        with Image.open(args.work / "minecraft/bliss-frames" / f"workshop-{frame}.png") as image:
            image.verify()
elif args.scene == "style":
    for action in ("press Effects", "tint ffcc88", "press Apply"):
        assert f"OPTICS_EDITOR_QA {action}" in log
    styles = [line for line in log.splitlines() if "[minecraft/MinecraftServer]: Portal style " in line]
    assert any(all(field in line for field in ("angleCadence:0.5f", "angleDensity:0.5f", "fps:30.0f", "tint:16764040")) for line in styles)
    before, after = log.split("QA_COMMAND capture style-front", 1)
    assert "density=1.0 captured=" in before.split("run optics style nearest fps 30")[-1]
    after = after.split("QA_COMMAND capture style-grazing")[0]
    # Terrain probes are sampled periodically. Allow one sample interval after the second screenshot.
    interval = log.split("QA_COMMAND capture style-front", 1)[1].split("QA_COMMAND server gamemode spectator")[0]
    assert "density=0.5 captured=true" in interval
    def refresh_counts(block):
        return [int(n) for n in re.findall(r"cached path=.*refreshed=(\d+) held=[1-9]\d* presentations=120", block)]
    front = refresh_counts(before)
    grazing = refresh_counts(after)
    assert front and grazing and min(grazing) < max(front) * .8, (front,grazing)
elif args.scene == "ridge":
    from PIL import Image
    centers = []
    for frame in ("ridge-viewer-front", "ridge-viewer-offset"):
        with Image.open(args.work / "minecraft/bliss-frames" / f"{frame}.png") as capture:
            im = capture.convert("RGB")
            assert im.size == (1280,720), im.size
            sky = []
            for x in range(im.width):
                r,g,b = im.getpixel((x,95))
                if b>85 and b>1.22*r and g>1.03*r: sky.append(x)
            assert len(sky)>400, frame
            center = (min(sky)+max(sky)) / 2
            marker = []
            for x in range(int(center)-45,int(center)+46):
                for y in range(203,300):
                    r,g,b = im.getpixel((x,y))
                    if r>95 and b>95 and r>1.35*g and b>1.45*g: marker.append(x)
            assert len(marker)>25 and abs(sum(marker)/len(marker)-center)<10, (frame,center,len(marker))
            centers.append(center)
    assert centers[0]-centers[1]>160, centers
elif args.scene == "travel":
    from PIL import Image
    for marker in ("GAP_PASSED", "DISABLED_PASSED", "HELD_CROSSED"):
        assert re.search(rf"\[minecraft/MinecraftServer\]: .*\[Server\] WORKSHOP_{marker}$", log, re.M), marker
    poses = re.findall(r"^OPTICS_WORKSHOP_QA Held across opening .*? center=(.*) camera=", log, re.M)
    assert len(poses)==2 and poses[0]==poses[1] and "OPTICS_WORKSHOP_INPUT right consumed=true" in log, poses
    tracked = dict(re.findall(r"^OPTICS_QA_OBSERVER (\w+) (.*)$", log, re.M))
    assert tracked["start"] != tracked["move"] == tracked["stop"], tracked
    centers = []
    for frame in ("initial", "moved", "placed"):
        with Image.open(args.work / "minecraft/bliss-frames" / f"observer-{frame}.png") as im:
            image = im.convert("RGB").resize((280,158))
            xs = []
            for y in range(24,125):
                for x in range(10,271):
                    r,g,b = image.getpixel((x,y))
                    if r>65 and r>1.7*g and g>1.25*b: xs.append(x)
            assert len(xs)>300, frame
            centers.append(sum(xs)/len(xs))
    assert centers[1]-centers[0]>35 and abs(centers[2]-centers[1])<12, centers
elif args.scene == "link":
    from PIL import Image, ImageStat

    objects = re.findall(r"^OPTICS_WORKSHOP_QA (\w+) PORTAL CUBIC markers=20 peer=([0-9a-f-]{36})", log, re.M)
    for names in (["Atrium", "Atrium", "Atrium", "Lobby"], ["Gallery"] * 4):
        matching = [(name, peer) for name, peer in objects if name in names]
        assert [name for name, peer in matching] == names and len({peer for name, peer in matching}) == 1, matching
    assert re.findall(r"^OPTICS_EDITOR_QA press Flip (\w+) → (\w+)", log, re.M) == [("South", "North"), ("North", "South")]

    def wall(frame):
        with Image.open(args.work / "minecraft/bliss-frames" / f"{frame}.png") as capture:
            image = capture.convert("RGB").resize((100, 100))
            red, green, blue = ImageStat.Stat(image.crop((55, 39, 61, 48))).mean
            assert max(red, green) > 2 * blue and max(red, green) > 1.3 * min(red, green), (frame, red, green, blue)
            return "lime" if green > red else "orange"

    walls = [wall(frame) for frame in ("linked", "linked-flipped", "linked-restored")]
    assert walls == ["lime", "orange", "lime"], walls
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
elif args.scene == "disconnected":
    from PIL import Image, ImageChops, ImageStat

    def capture(tag):
        with Image.open(args.work / "minecraft/bliss-frames" / f"disconnected-{tag}.png") as frame:
            return frame.convert("RGB").resize((960, 540))

    def mean(image, box):
        return ImageStat.Stat(image.crop(box)).mean

    reference = capture("reference")
    center = (467, 253, 491, 274)
    wall = (322, 221, 385, 263)
    for tag in ("viewer", "portal", "removed"):
        frame = capture(tag)
        diff = ImageChops.difference(frame, reference)
        # A black opening blows out both the nearby floor and the sky outside its silhouette.
        for region in ((20, 16, 130, 48), (220, 455, 740, 510)):
            assert max(mean(diff, region)) < 6, (tag, region, mean(diff, region))
        red, green, blue = mean(frame, center)
        assert green > red + 22 and blue > red + 22, (tag, "cyan stripe", red, green, blue)
        red, green, blue = mean(frame, wall)
        assert red > green + 38 and green > blue + 10, (tag, "orange wall", red, green, blue)
        difference = sum(mean(diff, wall)) / 3
        assert difference < 3 if tag == "removed" else 3 < difference < 45, (tag, difference)
    red, green, blue = mean(capture("occluded"), (405, 100, 555, 195))
    assert min(red, blue) > 2 * green, ("foreground block", red, green, blue)
    for tag in ("live", "nested", "relinked"):
        red, green, blue = mean(capture(tag), center)
        assert green > red + 25 and green > blue + 35, (tag, red, green, blue)
    nested_diff = ImageChops.difference(capture("nested"), capture("nested-clear"))
    assert sum(mean(nested_diff, (469, 243, 510, 278))) / 3 > 2, "missing shimmer inside the live portal"
    assert max(mean(nested_diff, (352, 222, 387, 264))) < 4, "shimmer escaped the nested screen"
    red, green, blue = mean(capture("mirror"), center)
    assert min(red, blue) > 1.4 * green, ("mirror", red, green, blue)
elif args.scene == "viewer":
    from PIL import Image
    ids = re.findall(r"^OPTICS_CAMERA_SELECTED (.*)$",log,re.M)
    assert len(ids)>=2 and ids[0]==ids[1], ids
    views = re.findall(r"^OPTICS_WORKSHOP_QA Lookout .* camera=(.*)$",log,re.M)
    assert "x=48, y=103, z=17" in views[0] and "pitch=-8.0" in views[1] and views[2]=="null", views
    for frame,x in [("viewer-front",.5),("viewer-back",.5),("viewer-offset",.338),("viewer-held-offset",.338),("viewer-aimed",.5)]:
        im=Image.open(args.work/"minecraft/bliss-frames"/(frame+".png")).convert("RGB")
        r,g,b=im.getpixel((int(x*im.width),int(.35*im.height)))
        assert (b>r and g>r*2) if frame=="viewer-aimed" else (b>g*2 and r>g), (frame,r,g,b)
    # Turn toward the display while the same camera image is held for 100 seconds.
    with Image.open(args.work / "minecraft/bliss-frames/viewer-held-angle.png") as image:
        r, g, b = image.convert("RGB").getpixel((image.width // 2, image.height // 2))
        assert b > 2 * g and r > g, ("held camera stripe", r, g, b)
    # Replacing the stripe and walking closer must preserve the old exposure until refresh.
    for tag in ("held-close", "live-close"):
        with Image.open(args.work / f"minecraft/bliss-frames/viewer-{tag}.png") as image:
            r, g, b = image.convert("RGB").getpixel((image.width // 2, image.height // 2))
            if tag == "held-close":
                assert b > 2 * g and r > g, (tag, r, g, b)
            else:
                assert g > r and g > 2 * b, (tag, r, g, b)
    with Image.open(args.work / "minecraft/bliss-frames/viewer-floor.png") as image:
        floor = image.convert("RGB")
        for u in (.42, .50, .58):
            for v in (.40, .52, .64):
                r, g, b = floor.getpixel((int(u * floor.width), int(v * floor.height)))
                assert min(r, b) > 1.35 * g, ("floor beneath lens", u, v, r, g, b)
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
