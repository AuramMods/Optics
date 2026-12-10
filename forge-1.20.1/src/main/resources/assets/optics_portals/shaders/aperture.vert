#version 330 core

uniform mat4 viewProjection;
uniform vec3 center;
uniform vec3 tangent;
uniform vec2 halfSize;
uniform float amplitude;
uniform float renderScale;
uniform vec2 jitter;

out vec2 aperturePosition;

void main() {
    vec2 corner = vec2(float(gl_VertexID & 1), float((gl_VertexID >> 1) & 1)) * 2.0 - 1.0;
    aperturePosition = corner * (halfSize + amplitude);
    vec3 position = center + tangent * aperturePosition.x + vec3(0.0, aperturePosition.y, 0.0);
    gl_Position = viewProjection * vec4(position, 1.0);
    gl_Position.xy = gl_Position.xy * renderScale + (renderScale - 1.0 + jitter) * gl_Position.w;
}
