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
        invoke("optics create 0 64 4 east 18 64 4 invalid 2 3", r"Use a wall-facing opening")
        invoke("optics create 0 64 4 east 0 64 4 east 2 3", r"Select two different openings")
        match = invoke("optics create 0 64 4 east 18 64 4 west 2 3",
                       r"Linked portal ([0-9a-f-]+) to ([0-9a-f-]+)")
        first, second = match.groups()
        invoke(f"optics inspect {second}", rf"minecraft:overworld 0, 64, 4 facing east.*{first}")
        invoke(f"optics edge {second} plain", r"Portal edge set to plain")
        invoke(f"optics shape {second} ring(1,0.35)", r"Portal shape set to ring\(outer=1,inner=0.35\)")
        invoke(f"optics edge {first} wispy 0.25 1.5", r"Portal edge set to wispy")
        invoke("optics list", r"1 linked portal pair")
    with server(str(args.java.resolve()), work, "restart.log") as invoke:
        invoke("optics list", r"1 linked portal pair")
        invoke(f"optics inspect {first}", r"Edge: wispy \(amplitude 0.25, speed 1.5\)")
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
        print("Passed: Creative wand use, independent selections, reset and Survival permission denial.")


if __name__ == "__main__":
    main()
