uniform usampler2D parentOwners;
uniform sampler2D lodDistances;
uniform uint parentView;
uniform vec4 exitPlane;
uniform int lodStamp;
uniform sampler2D parentSurface;
uniform bool parentDepthClip;

void clipParent(ivec2 pixel, vec3 apertureLocation) {
    if (parentView != 0u) {
        if (texelFetch(parentOwners, pixel, 0).r != parentView || dot(exitPlane, vec4(apertureLocation, 1.0)) >= -0.001) discard;
        if (parentDepthClip && gl_FragCoord.z <= texelFetch(parentSurface, pixel, 0).r) discard;
        if (lodStamp != 0) {
            vec2 farSurface = texelFetch(lodDistances, pixel, 0).rg;
            if (farSurface.y == float(lodStamp) && farSurface.x <= length(apertureLocation)) discard;
        }
    }
}

// View zero draws a disconnected surface into a separate RG32UI attachment.
// R stores the containing scene and a local ripple. G preserves the surface depth.
uvec2 apertureSample(uint view, vec3 local, float time) {
    if (view != 0u) return uvec2(view, 0u);
    float bend = sin(dot(local, vec3(1.35, 0.7, -1.1)) + time * 0.53);
    float phase = dot(local, vec3(1.6, 4.3, 2.1)) + 1.4 * bend - time * 0.85;
    float ripple = smoothstep(0.0, 0.95, sin(phase));
    ripple = mix(ripple, 0.32, smoothstep(0.5, 3.0, fwidth(phase)));
    return uvec2((parentView << 8u) | (1u + uint(round(ripple * 254.0))), floatBitsToUint(gl_FragCoord.z));
}
