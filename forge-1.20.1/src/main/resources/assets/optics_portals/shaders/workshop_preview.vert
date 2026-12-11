#version 330 core
layout(location = 0) in vec3 position;
layout(location = 1) in float shade;
layout(location = 2) in vec2 localUv;
uniform mat4 transform;
uniform vec3 wisp;
uniform int surface;
uniform vec3 axisU, axisV;
out vec2 uv;
out float intensity;
#include "hull_noise.glsl"
void main() {
    vec3 p = position;
    if (surface == 0 && wisp.x > 0.0)
        p += wisp.x * displacement(p * 2.7 + vec3(wisp.z, wisp.y, -wisp.y * 0.4));
    uv = localUv;
    if (surface != 0) {
        vec2 padding = sign(localUv) * wisp.x;
        p += axisU * padding.x + axisV * padding.y;
        uv += padding;
    }
    gl_Position = transform * vec4(p,1.0);
    intensity = shade;
}
