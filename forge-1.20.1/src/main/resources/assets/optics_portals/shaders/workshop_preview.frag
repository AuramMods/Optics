#version 330 core
in vec2 uv;
in float intensity;
uniform vec3 wisp;
uniform vec2 halfSize;
uniform int surface;
out vec4 color;
#include "rim_perlin.glsl"
void main() {
    if (surface != 0) {
        vec2 delta = abs(uv) - halfSize;
        float sd = length(max(delta,0.0)) + min(max(delta.x, delta.y),0.0);
        if (surface == 2) {
            vec2 q = uv / halfSize;
            float r = length(q);
            sd = (r - 1.0) / max(length(q / halfSize) / max(r,1e-5),1e-5);
        }
        if (sd > wisp.x || (sd >= -wisp.x && sd > wisp.x * rimOffset(uv,wisp.z,wisp.y))) discard;
    }
    color = vec4(vec3(1.0,0.75,0.333) * intensity,1.0);
}
