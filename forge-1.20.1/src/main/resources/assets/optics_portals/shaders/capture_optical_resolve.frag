#version 330 core
uniform usampler2D owners;
uniform sampler2D optical;
uniform sampler2D scatter;
uniform vec4 sourceCoordinates;
layout(location = 0) out vec4 opticalDepth;
layout(location = 1) out vec4 scattering;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 cell = ivec2((gl_FragCoord.xy - sourceCoordinates.xy) / sourceCoordinates.zw);
    ivec2 representative = ivec2(sourceCoordinates.xy + (vec2(cell) + 0.5) * sourceCoordinates.zw);
    uint winner = texelFetch(owners, pixel, 0).r;
    if (winner == 0u || winner != texelFetch(owners, representative, 0).r) discard;
    opticalDepth = texelFetch(optical, cell, 0);
    scattering = texelFetch(scatter, cell, 0);
}
