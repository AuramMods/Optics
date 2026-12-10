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
uniform bool rotating;
uniform vec4 rotor;
uniform vec2 rotorLight;

out vec4 vertexTint;
out vec2 textureUv;
out vec2 lightmap;
out vec3 worldNormal;
out vec3 viewNormal;
out float distanceToExit;

vec3 rotate(vec3 v) {
    float sine = sin(rotor.w);
    float cosine = cos(rotor.w);
    return cosine * v + sine * cross(rotor.xyz, v) + (1.0 - cosine) * rotor.xyz * dot(rotor.xyz, v);
}

void main() {
    vec3 modelPosition = rotating ? rotate(position) : position;
    vec3 modelNormal = rotating ? rotate(normal) : normal;
    gl_Position = destinationProjection * vec4(modelPosition + sectionOffset, 1.0);
    gl_Position.xy = gl_Position.xy * renderScale + (renderScale - 1.0 + jitter) * gl_Position.w;
    vertexTint = tint;
    textureUv = uv;
    lightmap = ((rotating ? rotorLight : light) + 8.0) / 256.0;
    worldNormal = sourceRotation * modelNormal;
    viewNormal = viewRotation * modelNormal;
    distanceToExit = dot(modelPosition, exitPlane.xyz) + exitPlane.w;
}
