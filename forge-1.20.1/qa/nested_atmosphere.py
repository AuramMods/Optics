"""Render the same nested ray with and without the middle world's fog."""

import argparse
from pathlib import Path
import zipfile


def make_reference(shader, archive):
    with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED) as target:
        for path in sorted((shader / "shaders").rglob("*")):
            if not path.is_file():
                continue
            name = path.relative_to(shader).as_posix()
            data = path.read_bytes()
            if name == "shaders/dimensions/composite3.fsh":
                call = b"destination = opticsPortalAncestorFog(destination, portalView, ray, distance);"
                assert data.count(call) == 1, "The reference must omit only the ancestor fog"
                data = data.replace(call, b"")
            target.writestr(name, data)


def verify(work):
    from PIL import Image, ImageChops, ImageStat

    trace = (work / "client" / "console.log").read_text()
    snapshots = [line for line in trace.splitlines() if line.startswith("QA_STATE ")]
    assert len(snapshots) == 3
    assert all("dimension=minecraft:overworld" in line and "visible=0 focused=0 gl=0" in line for line in snapshots)
    assert "pack=AuramBliss.zip " in snapshots[1]
    assert "OpenAL initialized on device No Output" in trace
    assert "QA client activations: 0" in (work / "foreground.log").read_text()
    assert trace.count("Optics nested portal probe depth=2 inactive=false gl=0") >= 3

    def frame(label):
        with Image.open(work / "client" / "minecraft" / "bliss-frames" / f"{label}.png") as image:
            assert image.size == (1280, 720)
            return image.convert("RGB")

    fog, reference, reload = (frame(name) for name in ("ancestor-fog", "no-ancestor-fog", "ancestor-fog-reload"))
    panel = (615, 340, 666, 380)
    outer = (380, 340, 440, 390)

    def difference(first, second, bounds):
        image = ImageChops.difference(first.crop(bounds), second.crop(bounds))
        return max(ImageStat.Stat(image).mean)

    no_fog = ImageStat.Stat(reference.crop(panel)).mean
    with_fog = ImageStat.Stat(fog.crop(panel)).mean
    darkened = min(clear - tinted for clear, tinted in zip(no_fog, with_fog))
    assert darkened > 40, f"The Nether segment did not attenuate the distant lantern panel ({darkened:.1f})"
    assert difference(fog, reference, outer) < 5, "Intermediate fog leaked outside the inner portal"
    assert difference(fog, reload, panel) < 8, "The fog changed after a shader reload"
    print(f"Fog between the two apertures attenuated the lantern panel by at least {darkened:.1f}/255 per channel.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--reference", nargs=2, type=Path, metavar=("SHADER_DIRECTORY", "AuramBliss.zip"))
    mode.add_argument("--verify", type=Path)
    args = parser.parse_args()
    if args.reference:
        make_reference(*args.reference)
    else:
        verify(args.verify)
