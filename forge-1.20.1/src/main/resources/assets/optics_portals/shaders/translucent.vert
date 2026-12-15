#version 330 core

layout(location = 0) in vec3 position;
layout(location = 1) in vec4 tint;
layout(location = 2) in vec2 uv;
layout(location = 3) in vec2 light;
layout(location = 5) in uint material;

uniform mat4 destinationProjection;
uniform vec3 sectionOffset;
uniform vec4 rotor;
uniform vec4 exitPlane;
uniform vec4 vesselCut;
out float vesselDistance;
uniform float renderScale;
uniform vec2 jitter;
uniform uint viewId;

out vec3 relativePosition;
out vec4 vertexTint;
out vec2 textureUv;
out vec2 lightmap;
out float distanceToExit;
flat out uint surfaceMaterial;

void main() {
    if (viewId == 0u) {
        vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
        gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
        return;
    }
    float cosine = cos(rotor.w);
    vec3 model = cosine * position + sin(rotor.w) * cross(rotor.xyz, position)
        + (1.0 - cosine) * rotor.xyz * dot(rotor.xyz, position);
    relativePosition = model + sectionOffset;
    gl_Position = destinationProjection * vec4(relativePosition, 1.0);
    gl_Position.xy = gl_Position.xy * renderScale + (renderScale - 1.0 + jitter) * gl_Position.w;
    vertexTint = tint;
    textureUv = uv;
    lightmap = clamp(light / 240.0, 0.0, 1.0);
    distanceToExit = dot(model, exitPlane.xyz) + exitPlane.w;
    vesselDistance = dot(model, vesselCut.xyz) + vesselCut.w;
    surfaceMaterial = material;
}
