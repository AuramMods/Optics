#version 330 core
uniform usampler2D owners;
uniform bool depthClip;
uniform sampler2D entryDepth;
uniform uint viewId;
uniform vec4 captureRegion;
uniform sampler2D capture0;
uniform sampler2D capture1;
uniform sampler2D capture2;
uniform sampler2D capture3;

layout(location = 0) out vec4 packedTerrain;
layout(location = 1) out vec4 specular;
layout(location = 2) out vec4 normalAndAo;

void main() {
    if (texelFetch(owners, ivec2(gl_FragCoord.xy), 0).r != viewId) discard;
    ivec2 samplePixel = ivec2((gl_FragCoord.xy - captureRegion.xy) * captureRegion.zw);
    float depth = texelFetch(capture3, samplePixel, 0).r;
    if (depth == 1.0 || (depthClip && depth <= texelFetch(entryDepth, ivec2(gl_FragCoord.xy), 0).r + 2.0 / 16777215.0)) discard;
    gl_FragDepth = depth;
    packedTerrain = texelFetch(capture0, samplePixel, 0);
    specular = texelFetch(capture1, samplePixel, 0);
    normalAndAo = texelFetch(capture2, samplePixel, 0);
}
