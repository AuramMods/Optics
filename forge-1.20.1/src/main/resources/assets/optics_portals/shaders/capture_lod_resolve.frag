#version 330 core
uniform usampler2D owners;
uniform uint viewId;
uniform float stamp;
uniform vec4 captureRegion;
uniform sampler2D capture0;
uniform sampler2D capture1;
uniform sampler2D capture2;
uniform sampler2D capture3;

layout(location = 0) out vec4 packedTerrain;
layout(location = 1) out vec4 specular;
layout(location = 2) out vec4 normalAndAo;
layout(location = 4) out vec2 lodDistance;

void main() {
    if (texelFetch(owners, ivec2(gl_FragCoord.xy), 0).r != viewId) discard;
    ivec2 samplePixel = ivec2((gl_FragCoord.xy - captureRegion.xy) * captureRegion.zw);
    lodDistance = texelFetch(capture3, samplePixel, 0).rg;
    if (lodDistance.y != stamp) discard;
    packedTerrain = texelFetch(capture0, samplePixel, 0);
    specular = texelFetch(capture1, samplePixel, 0);
    normalAndAo = texelFetch(capture2, samplePixel, 0);
}
