#version 330 core

uniform usampler2D children;
uniform sampler2D childDepth;
layout(location = 2) out float surface;
layout(location = 0) out uint owner;
layout(location = 1) out vec2 distanceAndStamp;

void main() {
    owner = texelFetch(children, ivec2(gl_FragCoord.xy), 0).r;
    if (owner == 0u) discard;
    surface = texelFetch(childDepth, ivec2(gl_FragCoord.xy), 0).r;
    distanceAndStamp = vec2(0.0);
}
