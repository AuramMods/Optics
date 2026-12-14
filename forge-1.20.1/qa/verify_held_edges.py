"""Run with the AuramBliss shaders directory, ModernGL, NumPy and a headless EGL context."""
from pathlib import Path
import sys

import moderngl
import numpy as np


bliss = Path(sys.argv[1])
optics = Path(__file__).resolve().parents[1] / 'src/main/resources/assets/optics_portals/shaders'
context = moderngl.create_context(standalone=True, backend='egl', require=430)
size = 96
extent = (size, size)
fragment = (optics / 'aperture.frag').read_text()
for name in ('rim_perlin.glsl', 'parent_mask.glsl'):
    fragment = fragment.replace(f'#include "{name}"', (optics / name).read_text())
mask = context.program(vertex_shader=(optics / 'aperture.vert').read_text(), fragment_shader=fragment)
quad = context.vertex_array(mask, [])
owners = context.texture(extent, 2, dtype='u4')
frame = context.framebuffer([owners])
depth = context.texture(extent, 1, np.ones(extent, 'f4'), dtype='f4')
depth.use(0)
mask['parentOwners'].value = mask['coverageTiles'].value = 1
mask['viewProjection'].write(np.eye(4, dtype='f4'))
mask['viewId'].value = 1
mask['renderScale'].value = 1
mask['tangent'].value = (1, 0, 0)
mask['up'].value = (0, 1, 0)
mask['halfSize'].value = (0.6, 0.8)
mask['amplitude'].value = 0.12
mask['edgeShape'].value = (1, -1)


def aperture(time, jitter):
    frame.use()
    frame.clear()
    mask['time'].value = time
    mask['jitter'].value = tuple(2 * component / size for component in jitter)
    quad.render(moderngl.TRIANGLE_STRIP, vertices=4)
    return np.frombuffer(owners.read(), 'u4').reshape(size, size, 2)[:, :, 0] == 1


capture = (bliss / 'lib/optics_portal_capture.glsl').read_text().replace(
    '#include "/lib/optics_portal_volume.glsl"', (bliss / 'lib/optics_portal_volume.glsl').read_text())
for unit, layout in enumerate(('rgba32f', 'rgba32ui', 'r32ui')):
    capture = capture.replace(f'layout({layout})', f'layout({layout}, binding={unit})')
shader = context.compute_shader('''#version 430
#define AURAM_OPTICS_FRAME_CACHE
#define AURAM_OPTICS_HISTORY_FX
#define AURAM_OPTICS_VOLUME_GRID
uniform sampler2D opticsPortalContexts;
uniform sampler2D opticsPortalEntryDepth;
''' + capture + '''
layout(local_size_x=8, local_size_y=8) in;
layout(rgba32f, binding=3) writeonly uniform image2D result;
void main() {
    ivec2 pixel = ivec2(gl_GlobalInvocationID.xy);
    ivec2 address;
    vec3 ray = normalize(vec3((vec2(pixel) + 0.5 - 48.0) / 96.0, 1.0));
    vec4 sampleValue = opticsReadCapture(1, pixel, ray, opticsCaptureInfo(1), address);
    if (sampleValue.a != 0.0) sampleValue.g = float(imageLoad(opticsCaptureKeys, address).r);
    imageStore(result, pixel, sampleValue);
}
''')
table = np.zeros((2, 80, 4), 'f4')
view = table[1]
view[27] = (3, 1, 1, 0)
view[28] = (0, 0, size, size)
view[29:32, :3] = np.eye(3)
view[32:35, :3] = ((size, 0, 0), (0, size, 0), (size / 2, size / 2, 1))
contexts = context.texture((80, 2), 4, dtype='f4')
contexts.use(2)
shader['opticsPortalContexts'].value = 2
atlas = np.full((size + 2, size + 2, 4), 999, 'f4')
pixels = atlas[1:-1, 1:-1]
keys = np.ones(atlas.shape, 'u4')
faces = np.ones(atlas.shape[:2], 'u4')
images = []
for unit, data in enumerate((atlas, keys, faces)):
    image = context.texture(data.shape[:2], 1 if data.ndim == 2 else 4, dtype=data.dtype.str[1:])
    image.bind_to_image(unit)
    images.append((image, data))
result = context.texture(extent, 4, dtype='f4')
result.bind_to_image(3)


def replay():
    contexts.write(table)
    for image, data in images:
        image.write(data)
    shader.run(size // 8, size // 8)
    context.memory_barrier()
    return np.frombuffer(result.read(), 'f4').reshape(size, size, 4)


recorded = aperture(1, (0, 0))
assert 1000 < recorded.sum() < size * size
assert (aperture(1.1, (0, 0)) & ~recorded).any()
assert np.array_equal(aperture(1, (0, 0)), recorded)
pixels[:] = 0
pixels[recorded] = (0.25, 0, 0, 5)
current = aperture(1, (0.75, -0.75))
view[31, :2] = (-0.75, 0.75)
view[34, :2] += view[31, :2]
for mode in (2, 3):
    view[27, 0] = mode
    held = replay()[current]
    print(f'Mode {mode}: {sum(held[:, 3] == 0)} holes in {len(held)} jittered wisp pixels')
    assert np.all(held == [0.25, 1, 0, 5])

view[34, :2] -= view[31, :2]
view[31, :2] = 0
view[35, 0] = 5
view[36, 0] = 5 / size
pixels[:] = (0.25, 0, 0, 5)
pixels[:, 1::2, 0] = 0.75
assert np.all(replay()[:, ::2] == [0.75, 1, 0, 5])
keys[1:-1, 2:-1:2, 0] = 2
mirrors = replay()
assert np.all(mirrors[:, ::2] == [0.25, 1, 0, 5])
assert np.all(mirrors[:, 1::2] == [0.75, 2, 0, 5])
view[35:37, 0] = 0
pixels[:, :4, 3] = (-1, -2, -9, 5)
assert np.array_equal(replay()[:, :, 3], pixels[:, :, 3])
pixels[:] = 0
assert not replay().any()

view[27, 0] = 2
view[66:70] = view[70:74] = np.eye(4)
view[74, 3] = 1
depth.use(0)
shader['opticsPortalEntryDepth'].value = 0
pixels[:] = (0.25, 0, 0, 5)
pixels[:, 1::2, 0] = 0.75
faces[:] = 67
assert not replay().any()
faces[1:-1, 1:-1:2] = 68
assert np.all(replay() == [0.25, 1, 0, 5])
print('Held mirror boundaries, atlas isolation, hit tags and volume faces passed')
