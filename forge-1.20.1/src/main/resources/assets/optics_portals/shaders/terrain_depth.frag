#version 330 core

uniform usampler2D owners;
uniform uint viewId;

void main() {
    if (texelFetch(owners, ivec2(gl_FragCoord.xy), 0).r != viewId) discard;
}
