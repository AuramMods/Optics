#version 330 core

layout(location = 0) in vec3 position;

uniform mat4 viewProjection;
uniform vec3 origin;
uniform vec4 rotation;
uniform vec3 wisp; // world amplitude, animated phase, stable object seed
uniform float renderScale;
uniform vec2 jitter;

#include "hull_noise.glsl"

out vec3 apertureLocation;
out vec3 localPosition;

void main() {
    localPosition = position;
    vec3 local = position;
    if (wisp.x > 0.0) local += wisp.x * displacement(position * 2.7 + vec3(wisp.z, wisp.y, -wisp.y*0.4));
    vec3 v = local + 2.0 * cross(rotation.xyz, cross(rotation.xyz, local) + rotation.w * local);
    apertureLocation = origin + v;
    gl_Position = viewProjection * vec4(apertureLocation, 1.0);
    gl_Position.xy = gl_Position.xy * renderScale + (renderScale - 1.0 + jitter) * gl_Position.w;
}
