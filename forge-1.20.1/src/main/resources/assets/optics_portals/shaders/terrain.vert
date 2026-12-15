#version 330 core

layout(location = 0) in vec3 position;
layout(location = 1) in vec4 tint;
layout(location = 2) in vec2 uv;
layout(location = 3) in vec2 light;
layout(location = 4) in vec3 normal;
layout(location = 5) in uint material;
layout(location = 6) in vec3 positionSine;
layout(location = 7) in vec3 positionCosine;
layout(location = 8) in vec3 normalSine;
layout(location = 9) in vec3 normalCosine;
layout(location = 10) in vec2 beltScroll;

uniform mat4 destinationProjection;
uniform mat3 sourceRotation;
uniform mat3 viewRotation;
uniform vec3 sectionOffset;
uniform vec4 exitPlane;
uniform vec4 vesselCut;
out float vesselDistance;
uniform float renderScale;
uniform vec2 jitter;
uniform int rotating;
uniform vec4 rotor;
uniform vec2 rotorLight;
uniform vec3 wheel;

flat out uint surfaceMaterial;
out float mappedEmission;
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
    vec3 modelPosition = position;
    vec3 modelNormal = normal;
    textureUv = uv;
    if (rotating == 2) {
        modelPosition += positionSine * wheel.x + positionCosine * wheel.y;
        modelNormal += normalSine * wheel.x + normalCosine * wheel.y;
        textureUv += beltScroll * wheel.z;
    }
    if (rotating != 0) {
        modelPosition = rotate(modelPosition);
        modelNormal = rotate(modelNormal);
    }
    gl_Position = destinationProjection * vec4(modelPosition + sectionOffset, 1.0);
    gl_Position.xy = gl_Position.xy * renderScale + (renderScale - 1.0 + jitter) * gl_Position.w;
    vertexTint = tint;
    lightmap = clamp((rotating == 1 || rotating == 2 ? rotorLight : light) / 240.0, 0.0, 1.0);
    surfaceMaterial = material;
    mappedEmission = material == 2u ? 0.5 : material == 3u && normal.y < -0.5 ? 0.85 : 0.0;
    worldNormal = sourceRotation * modelNormal;
    viewNormal = viewRotation * modelNormal;
    distanceToExit = dot(modelPosition, exitPlane.xyz) + exitPlane.w;
    vesselDistance = dot(modelPosition, vesselCut.xyz) + vesselCut.w;
}
