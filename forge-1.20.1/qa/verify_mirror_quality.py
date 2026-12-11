"""Verify mirror-quality.txt and workshop-polish.txt on the selective AuramBliss client."""
import re
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageStat


def frame(work, name):
    with Image.open(work / 'minecraft/bliss-frames' / (name + '.png')) as im:
        assert im.size == (1280, 720), im.size
        return im.convert('RGB')


def quality(work):
    log = (work / 'console.log').read_text()
    assert 'depth=5 cycle=true gl=0' in log
    assert re.search(r'QA_PIPELINE presentations=[1-9]\d* mismatches=0', log)
    history = [(float(fade), float(interval), int(texture)) for fade, interval, texture in
               re.findall(r'OPTICS_QA_HISTORY fade=(\S+) interval=(\S+) previous=(\d+)', log)]
    assert any(fade == 0.1 and interval > 0 and texture > 0 for fade, interval, texture in history), history
    assert any(fade == 0 for fade, _, _ in history), history
    a = frame(work, 'still-a').crop((475, 270, 811, 505))
    b = frame(work, 'still-b').crop((475, 270, 811, 505))
    drift = ImageStat.Stat(ImageChops.difference(a, b)).mean
    assert max(drift) < 8, drift

    def horizontal_contrast(name):
        im = frame(work, name).convert('L')
        diff = ImageChops.difference(im.crop((491, 300, 800, 435)), im.crop((490, 300, 799, 435)))
        return ImageStat.Stat(diff).rms[0]

    sharp, soft = map(horizontal_contrast, ('still-a', 'gaussian-grid'))
    assert sharp > 3 and 0.4 < soft < sharp * 0.75, (sharp, soft)
    for suffix in 'abc':
        # Include the opening and all four edges of the dark outer mirror.
        patch = frame(work, 'night-wisps-' + suffix).crop((330, 110, 948, 552))
        bright = sum(min(rgb) > 185 for rgb in patch.getdata())
        assert bright < 12, (suffix, bright)
    print('Four reflections, fifth terminated; stationary 3 Hz grid mean channel drift', drift,
          'and nearest/Gaussian luminance step RMS', sharp, soft)


def workshop(work):
    log = (work / 'console.log').read_text()
    for token in ('OPTICS_QA_PERSPECTIVE THIRD_PERSON_FRONT', 'OPTICS_QA_PERSPECTIVE SHOULDER_SURFING',
                  'Removed mirror Command Mirror', 'file/FA+Player-v1.1.zip', 'OPTICS_EDITOR_QA press No',
                  'OPTICS_EDITOR_QA press Yes', '0 workshop object(s)', 'focused=0 gl=0'):
        assert token in log, token
    roi = (810, 165, 1193, 440)
    for state in ('moving', 'frozen'):
        a, b = (frame(work, 'preview-' + state + '-' + t).crop(roi) for t in 'ab')
        rms = ImageStat.Stat(ImageChops.difference(a, b)).rms[0]
        assert (rms > 5 if state == 'moving' else rms == 0), (state, rms)
    for name in ('front-facing-away', 'shoulder-mirror', 'animated-player', 'player-mirror-removed'):
        pixels = frame(work, name).crop((340, 160, 940, 510)).getdata()
        red = sum(r > 30 and r > 1.6 * max(g, b) for r, g, b in pixels)
        yellow = sum(r > 65 and g > 45 and r < 2*g and min(r, g) > 1.7*b for r, g, b in pixels)
        assert (max(red, yellow) < 100 if name.endswith('removed') else min(red, yellow) > 1500), (name, red, yellow)
    # The diamond shoulders spread when the animated player crouches. Translation of the
    # camera alone would preserve the horizontal span of the chestplate.
    shoulder_widths = []
    for pose in ('animated-player', 'crouching-player'):
        armor = frame(work, pose).crop((585, 300, 695, 505))
        xs = [i % armor.width for i, (r, g, b) in enumerate(armor.getdata()) if b > 90 and g > 80 and min(g, b) > r * 1.45]
        assert len(xs) > 100, (pose, len(xs))
        shoulder_widths.append(max(xs) - min(xs) + 1)
    assert shoulder_widths[1] >= shoulder_widths[0] + 3, shoulder_widths
    print('Camera markers, preview wisps and deletion passed. Standing/crouching armor widths:', shoulder_widths)


if __name__ == '__main__':
    {'quality': quality, 'workshop': workshop}[sys.argv[1]](Path(sys.argv[2]))
