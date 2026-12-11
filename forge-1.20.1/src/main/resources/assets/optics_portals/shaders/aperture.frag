#version 330 core

uniform sampler2D localDepth;
uniform usampler2D coverageTiles;
uniform ivec3 tileLayout; // Internal-pixel origin and tile edge; zero edge selects exact testing.
uniform usampler2D parentOwners;
uniform sampler2D lodDistances;
uniform sampler2D shapeDistances;
uniform uint parentView;
uniform vec4 exitPlane;
uniform int lodStamp;
uniform vec2 halfSize;
uniform float amplitude;
uniform float time;
uniform float seed;
uniform uint viewId;
uniform vec2 edgeShape;
uniform vec2 outlineSteps;
uniform bool masked;
uniform bool hosted;
in vec2 hostUv;
uniform sampler2D apertureMask;

in vec2 aperturePosition;
in vec3 apertureLocation;
layout(location = 0) out uint owner;

#include "rim_perlin.glsl"

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    if (tileLayout.z > 0) {
        uint tag = texelFetch(coverageTiles, (pixel - tileLayout.xy) / tileLayout.z, 0).r;
        if (tag == 1u) discard;
        if (tag == 2u) { owner = viewId; return; }
    }
    if (parentView != 0u) {
        if (texelFetch(parentOwners, pixel, 0).r != parentView || dot(exitPlane, vec4(apertureLocation, 1.0)) >= -0.001) discard;
        if (lodStamp != 0) {
            vec2 farSurface = texelFetch(lodDistances, pixel, 0).rg;
            if (farSurface.y == float(lodStamp) && farSurface.x <= length(apertureLocation)) discard;
        }
    }
    float sceneDepth = texelFetch(localDepth, pixel, 0).r;
    if (hosted) {
        // Admit only the coplanar host sample. The separate entry-depth attachment still uses GL_LESS.
        if (sceneDepth >= 1.0 || abs(sceneDepth - gl_FragCoord.z) > 3.0 / 16777215.0) discard;
    } else if (gl_FragCoord.z >= sceneDepth) discard;
    vec2 uv = aperturePosition / (2.0 * halfSize) + 0.5;
    if (masked) {
        vec2 spriteUv = hosted ? hostUv : vec2(uv.x, 1.0 - uv.y);
        if (any(lessThan(spriteUv, vec2(0))) || any(greaterThanEqual(spriteUv, vec2(1)))) discard;
        ivec2 maskPixel = ivec2(spriteUv * vec2(textureSize(apertureMask, 0)));
        if (texelFetch(apertureMask, maskPixel, 0).r < 0.5) discard;
    }
    vec2 outlinePosition = aperturePosition;
    if (outlineSteps.x > 0.0)
        outlinePosition = ((floor(uv * outlineSteps) + 0.5) / outlineSteps - 0.5) * (2.0 * halfSize);
    vec2 delta = abs(outlinePosition) - halfSize;
    float distanceToEdge = length(max(delta, 0.0)) + min(max(delta.x, delta.y), 0.0);
    if (distanceToEdge > amplitude) discard;
    if (edgeShape.y < 0.0) {
        vec2 q = outlinePosition / halfSize;
        float r = length(q);
        distanceToEdge = (r - 1.0) / max(length(q / halfSize) / max(r, 1e-5), 1e-5);
    } else if (edgeShape.y > 0.0) {
        // Match PortalShapeTextures, retaining the original padding for small wisps.
        vec2 shapeUv = outlinePosition / (2.0 * (halfSize + max(0.5, ceil(amplitude * 2.0) * 0.5))) + 0.5;
        distanceToEdge = max(distanceToEdge, textureLod(shapeDistances, shapeUv, 0.0).r);
    }
    if (distanceToEdge > amplitude) discard;
    if (amplitude > 0.0 && distanceToEdge >= -amplitude) {
        if (distanceToEdge > rimOffset(outlinePosition, seed, time * edgeShape.x) * amplitude) discard;
    }
    owner = viewId;
}
