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

float gradient(vec3 vertex, vec3 displacement) {
    vec3 hash = vec3(dot(vertex, vec3(127.1, 311.7, 74.7)),
        dot(vertex, vec3(269.5, 183.3, 246.1)), dot(vertex, vec3(113.5, 271.9, 124.6)));
    return dot(fract(sin(hash) * 43758.5453) * 2.0 - 1.0, displacement);
}

float perlin(vec3 point) {
    vec3 origin = floor(point);
    vec3 f = fract(point);
    vec3 weight = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    float nx00 = mix(gradient(origin, f), gradient(origin + vec3(1, 0, 0), f - vec3(1, 0, 0)), weight.x);
    float nx10 = mix(gradient(origin + vec3(0, 1, 0), f - vec3(0, 1, 0)),
        gradient(origin + vec3(1, 1, 0), f - vec3(1, 1, 0)), weight.x);
    float nx01 = mix(gradient(origin + vec3(0, 0, 1), f - vec3(0, 0, 1)),
        gradient(origin + vec3(1, 0, 1), f - vec3(1, 0, 1)), weight.x);
    float nx11 = mix(gradient(origin + vec3(0, 1, 1), f - vec3(0, 1, 1)),
        gradient(origin + vec3(1, 1, 1), f - vec3(1, 1, 1)), weight.x);
    return mix(mix(nx00, nx10, weight.y), mix(nx01, nx11, weight.y), weight.z);
}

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
        // The distance field includes half a block of padding on each side.
        vec2 shapeUv = outlinePosition / (2.0 * halfSize + 1.0) + 0.5;
        distanceToEdge = max(distanceToEdge, textureLod(shapeDistances, shapeUv, 0.0).r);
    }
    if (distanceToEdge > amplitude) discard;
    if (amplitude > 0.0 && distanceToEdge >= -amplitude) {
        vec3 noisePosition = vec3(outlinePosition * 3.2 + seed, time * edgeShape.x);
        float offset = perlin(noisePosition) * 0.7 + perlin(noisePosition * 2.19) * 0.3;
        if (distanceToEdge > clamp(offset * 1.6, -1.0, 1.0) * amplitude) discard;
    }
    owner = viewId;
}
