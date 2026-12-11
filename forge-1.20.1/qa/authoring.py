"""Exercise Optics commands and persistence using a disposable Forge server."""

import argparse
from contextlib import contextmanager
from pathlib import Path
import queue
import re
import shutil
import subprocess
import tempfile
import threading
import time


@contextmanager
def server(java, work, log_name, *java_options):
    launch = "@libraries/net/minecraftforge/forge/1.20.1-47.4.10/unix_args.txt"
    process = subprocess.Popen(
        [java, "-Xms512m", "-Xmx2g", *java_options, launch, "nogui"],
        cwd=work, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        text=True, bufsize=1,
    )
    output = queue.Queue()

    def collect():
        with (work / log_name).open("w", buffering=1) as log:
            for line in process.stdout:
                log.write(line)
                output.put(line)
        output.put(None)

    reader = threading.Thread(target=collect, daemon=True)
    reader.start()

    def command(text, expected):
        if text:
            process.stdin.write(text + "\n")
            process.stdin.flush()
        deadline = time.monotonic() + 120
        while time.monotonic() < deadline:
            try:
                line = output.get(timeout=max(0, deadline - time.monotonic()))
            except queue.Empty:
                break
            if line is None:
                break
            match = re.search(expected, line)
            if match:
                return match
        raise RuntimeError(f"{text or 'Server startup'} did not produce {expected!r}. See {work / log_name}")

    try:
        command(None, r"Done \([0-9.]+s\)!")
        yield command
    finally:
        if process.poll() is None:
            try:
                process.stdin.write("stop\n")
                process.stdin.flush()
                process.wait(timeout=30)
            except BrokenPipeError:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
        reader.join(timeout=5)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java", type=Path, required=True)
    parser.add_argument("--forge-server", type=Path, required=True, help="Installed Forge 47.4.10 server")
    parser.add_argument("--jar", type=Path, required=True, help="Reobfuscated Optics Portals JAR")
    parser.add_argument("--wand-probe", type=Path, help="Optional reobfuscated authoring QA JAR")
    args = parser.parse_args()
    work = Path(tempfile.mkdtemp(prefix="optics-authoring-")).resolve()
    print(f"Disposable server and logs at {work}", flush=True)
    (work / "mods").mkdir()
    (work / "libraries").symlink_to(args.forge_server.resolve() / "libraries", target_is_directory=True)
    shutil.copy2(args.jar, work / "mods" / args.jar.name)
    (work / "eula.txt").write_text("eula=true\n")
    (work / "server.properties").write_text(
        "server-ip=127.0.0.1\nserver-port=0\nonline-mode=false\n"
        "level-type=minecraft:flat\ngenerate-structures=false\nview-distance=3\nsimulation-distance=3\n"
    )
    with server(str(args.java.resolve()), work, "create.log") as invoke:
        invoke("optics list", r"0 linked portal pair")
        invoke("optics create 0 64 4 east 18 64 4 invalid 2 3", r"Use north, south, east or west")
        invoke("optics create 0 64 4 east 0 64 4 east 2 3", r"Select two different openings")
        match = invoke("optics create 0 64 4 east 18 64 4 west 2 3",
                       r"Linked portal ([0-9a-f-]+) to ([0-9a-f-]+)")
        first, second = match.groups()
        invoke(f"optics inspect {second}", rf"minecraft:overworld 0, 64, 4 facing east.*{first}")
        invoke(f"optics edge {second} plain", r"Portal edge set to plain")
        invoke(f"optics shape {second} ring(1,0.35)", r"Portal shape set to ring\(outer=1,inner=0.35\)")
        invoke(f"optics edge {first} wispy 100 1.5", r"Portal edge set to wispy")
        invoke(f"optics animate {second} 0 3.5 0 45 19 0 100 sine ping_pong", r"Animating portal endpoint")
        mirror = invoke("optics mirror 8 64 0 north 3 4", r"Created mirror ([0-9a-f-]+)").group(1)
        invoke("forceload add 0 0", r"forceload|force load")
        invoke("setblock 8 64 0 minecraft:diamond_ore", r"Changed the block")
        invoke(f"optics attach {mirror} 8 64 0 up", r"Attached .* to up face")
        invoke(f"optics style {mirror} mask sprites optics_portals:ores", r"maskSprites")
        invoke("setblock 0 100 0 minecraft:stone", r"Changed the block")
        volume = invoke("optics volume create 0 100 0 2 101 1 minecraft:the_nether 42 70 4 clockwise_90",
                        r"Created volume portal ([0-9a-f-]+) with 1 block").group(1)
        invoke(f"optics style {second} preset pixel_mirror", r"columns:48")
        invoke(f"optics style {second} fps 30", r"fps:30.0f")
        invoke(f"optics style {second} history 1 2 0.5", r"halfLife:2.0f")
        invoke(f"optics style {second} classification tiles", r"coverageTiles:1b")
        invoke(f"optics style {second} effect auram:depth_tint 1 0 0.5 0.25", r"auram:depth_tint")
        invoke(f"optics style {second} haze ffaadd 0.4", r"haze:0.4f")
        invoke(f"optics style {second} grazing 35 75 3", r"grazingBlur:3.0f")
        invoke(f"optics style {second} warp 1 8 2", r"instabilityWarp:8.0f")
        invoke(f"optics style {second} curve medium 0.01 0.8 0.6 1", r"ratio:0.6f")
        invoke(f"optics style {first}", r" [0-9a-f-]+ \(inherited\)")
        invoke(f"optics style {volume} desaturation 0.8", r"desaturation:0.8f")
        invoke("optics list", r"1 linked portal pair.*1 mirror.*1 volume portal")
    with server(str(args.java.resolve()), work, "restart.log") as invoke:
        invoke("optics list", r"1 linked portal pair.*1 mirror.*1 volume portal")
        invoke(f"optics inspect {second}", r"100 ticks \(sine, ping_pong\)")
        invoke(f"optics inspect {mirror}", r"view-only up face of minecraft:diamond_ore")
        invoke(f"optics style {mirror}", r"maskSprites")
        style = invoke(f"optics style {second}", r"Portal style .*fps:30.0f.*").group()
        assert all(field in style for field in ("halfLife:2.0f", "coverageTiles:1b", "auram:depth_tint", "w:0.25f", "grazingBlur:3.0f", "instabilityWarp:8.0f", "ratio:0.6f", "haze:0.4f")), style
        invoke(f"optics style {volume}", r"desaturation:0.8f")
        invoke(f"optics style {second} reset", r"\(inherited\)")
        invoke(f"optics volume inspect {volume}", r"shows minecraft:the_nether from 42, 70, 4, rotation clockwise_90")
        invoke(f"optics volume remove {volume}", r"Removed volume portal")
        invoke(f"optics remove {mirror}", r"Removed mirror")
        invoke(f"optics inspect {first}", r"Edge: wispy \(amplitude 100.0, speed 1.5\)")
        invoke(f"optics inspect {second}", r"Shape: ring\(outer=1,inner=0.35\)")
        invoke(f"optics edge {second} plain", r"Portal edge set to plain")
        invoke(f"optics inspect {first}", r"Edge: plain")
        invoke(f"optics remove {second}", rf"Removed linked portal {first}")
        invoke(f"optics inspect {first}", r"No portal found")
        invoke("optics list", r"0 linked portal pair")
    print("Passed: create, inspect both endpoint IDs, persist shape and edge controls across restart, and remove both ends.")
    if args.wand_probe:
        shutil.copy2(args.wand_probe, work / "mods" / args.wand_probe.name)
        with server(str(args.java.resolve()), work, "wand.log", "-Doptics.authoring.qa=wand") as invoke:
            invoke(None, "OPTICS_AUTHORING_QA wand passed")
        with server(str(args.java.resolve()), work, "workshop-restart.log", "-Doptics.authoring.qa=workshop-restart") as invoke:
            invoke(None, "OPTICS_WORKSHOP_QA persistence passed")
        print("Passed: linked workshop objects and viewer camera persisted across restart.")
        print("Passed: Creative wand use, independent selections, reset and Survival permission denial.")


if __name__ == "__main__":
    main()
