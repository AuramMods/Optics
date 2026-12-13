#version 330 core

uniform sampler2D localDepth;
uniform uint viewId;

layout(location = 0) out uvec2 owner;

in vec3 apertureLocation;
in vec3 localPosition;
uniform float time;
#include "parent_mask.glsl"

void main() {
    clipParent(ivec2(gl_FragCoord.xy), apertureLocation);
    // The nearest surface wins in the mask's depth buffer, which later clips the destination per pixel.
    // Accept the matching source block despite fixed-point depth rounding. Store the true
    // face depth so the back of a block touching the destination box stays outside.
    float surface = texelFetch(localDepth, ivec2(gl_FragCoord.xy), 0).r;
    if (gl_FragCoord.z > surface + 2.0 / 16777215.0) discard;
    owner = apertureSample(viewId, localPosition, time);
}
