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
