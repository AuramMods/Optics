#version 330 core

layout(location = 0) in vec3 position;

uniform mat4 viewProjection;
uniform vec3 origin;
uniform vec4 rotation;
uniform float renderScale;
uniform vec2 jitter;

void main() {
    vec3 v = position + 2.0 * cross(rotation.xyz, cross(rotation.xyz, position) + rotation.w * position);
    gl_Position = viewProjection * vec4(origin + v, 1.0);
    gl_Position.xy = gl_Position.xy * renderScale + (renderScale - 1.0 + jitter) * gl_Position.w;
}
