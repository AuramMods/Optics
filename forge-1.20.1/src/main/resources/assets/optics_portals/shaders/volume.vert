#version 330 core

layout(location = 0) in vec3 position;

uniform mat4 viewProjection;
uniform vec3 origin;
uniform float renderScale;
uniform vec2 jitter;

void main() {
    gl_Position = viewProjection * vec4(origin + position, 1.0);
    gl_Position.xy = gl_Position.xy * renderScale + (renderScale - 1.0 + jitter) * gl_Position.w;
}
