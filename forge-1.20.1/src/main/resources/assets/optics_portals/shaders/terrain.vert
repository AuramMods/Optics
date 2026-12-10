#version 330 core

layout(location = 0) in vec3 position;
layout(location = 1) in vec4 tint;
layout(location = 2) in vec2 uv;
layout(location = 3) in vec2 light;
layout(location = 4) in vec3 normal;

uniform mat4 destinationProjection;
uniform mat3 sourceRotation;
uniform mat3 viewRotation;
uniform vec3 sectionOffset;
uniform vec4 exitPlane;
uniform float renderScale;
uniform vec2 jitter;

out vec4 vertexTint;
out vec2 textureUv;
out vec2 lightmap;
out vec3 worldNormal;
out vec3 viewNormal;
out float distanceToExit;

void main() {
    gl_Position = destinationProjection * vec4(position + sectionOffset, 1.0);
    gl_Position.xy = gl_Position.xy * renderScale + (renderScale - 1.0 + jitter) * gl_Position.w;
    vertexTint = tint;
    textureUv = uv;
    lightmap = (light + 8.0) / 256.0;
    worldNormal = sourceRotation * normal;
    viewNormal = viewRotation * normal;
    distanceToExit = dot(position, exitPlane.xyz) + exitPlane.w;
}
