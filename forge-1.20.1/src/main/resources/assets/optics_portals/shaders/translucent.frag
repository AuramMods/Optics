#version 330 core

uniform sampler2D blockAtlas;
uniform usampler2D owners;
uniform sampler2D opaqueDepth;
uniform sampler2D lodDistances;
uniform sampler2D contexts;
uniform sampler2D entryDepth;
uniform sampler2D childSurface;
uniform uint viewId;
uniform bool depthClip;
uniform int lodStamp;
uniform bool mirrored;
uniform vec2 depthProjection;
uniform vec4 sourceCoordinates;

in vec3 relativePosition;
in vec4 vertexTint;
in vec2 textureUv;
in vec2 lightmap;
in float distanceToExit;
in float vesselDistance;
flat in uint surfaceMaterial;

layout(location = 0) out vec4 opticalDepth;
layout(location = 1) out vec4 scattering;

float segmentEnd(ivec2 pixel, int view, int winner, vec3 position, float distance, float scale) {
    if (winner == view) return 0.0;
    int child = winner;
    while (child > view) {
        int parent = int(texelFetch(contexts, ivec2(10, child), 0).z);
        if (parent == view) {
            vec4 plane = texelFetch(contexts, ivec2(11, child), 0);
            if (dot(plane.xyz, plane.xyz) == 0.0) {
                float boundary = texelFetch(childSurface, pixel, 0).r;
                float w = depthProjection.y / (boundary * 2.0 - 1.0 + depthProjection.x);
                return w * gl_FragCoord.w * distance;
            }
            mat3 toDestination = mat3(texelFetch(contexts, ivec2(12, view), 0).xyz,
                texelFetch(contexts, ivec2(13, view), 0).xyz, texelFetch(contexts, ivec2(14, view), 0).xyz);
            float alignment = dot(toDestination * plane.xyz, position / distance);
            return abs(alignment) > 1e-6 ? plane.w * scale / alignment : -1.0;
        }
        if (parent >= child) break;
        child = parent;
    }
    return -1.0;
}

void main() {
    if (viewId == 0u) {
        opticalDepth = vec4(0.0);
        scattering = vec4(0.0);
        return;
    }
    ivec2 pixel = ivec2(sourceCoordinates.xy + gl_FragCoord.xy * sourceCoordinates.zw);
    if (vesselDistance < 0.0 || distanceToExit > 0.0001) discard;
    if (depthClip && gl_FragCoord.z <= texelFetch(entryDepth, pixel, 0).r + 2.0 / 16777215.0) discard;
    int view = int(viewId);
    int winner = int(texelFetch(owners, pixel, 0).r);
    vec4 environment = texelFetch(contexts, ivec2(3, view), 0);
    if (environment.a != 1.0) discard;

    float distance = length(relativePosition);
    float opaqueDistance = segmentEnd(pixel, view, winner, relativePosition, distance, environment.y);
    if (winner != view) {
        // A winning child guarantees that this ray got to the child's plane.
        // The published opaque depth belongs to the last view, which may have a different scale.
        if (distance >= opaqueDistance) discard;
    } else {
        float nearDepth = texelFetch(opaqueDepth, pixel, 0).r;
        if (gl_FragCoord.z >= nearDepth) discard;
        opaqueDistance = texelFetch(contexts, ivec2(0, view), 0).a;
        if (nearDepth < 1.0) {
            // clip.z = -projection[2].z * clip.w + projection[3].z
            float opaqueW = depthProjection.y / (nearDepth * 2.0 - 1.0 + depthProjection.x);
            opaqueDistance = opaqueW * gl_FragCoord.w * distance;
        }
        if (lodStamp != 0) {
            vec2 lod = texelFetch(lodDistances, pixel, 0).rg;
            if (lod.y == float(lodStamp)) {
                if (distance >= lod.x) discard;
                opaqueDistance = min(opaqueDistance, lod.x);
            }
        }
    }

    bool entering = gl_FrontFacing != mirrored;
    if (surfaceMaterial != 1u && !entering) discard;
    vec4 texel = texture(blockAtlas, textureUv);
    vec3 albedo = pow(max(texel.rgb * vertexTint.rgb, vec3(0.0)), vec3(2.2));
    vec4 sky = texelFetch(contexts, ivec2(1, view), 0);
    vec3 blockTint = texelFetch(contexts, ivec2(4, view), 0).rgb;
    vec3 illumination = vec3(max(environment.r, 0.035))
        + sky.rgb * sky.a * lightmap.y * lightmap.y
        + blockTint * lightmap.x * lightmap.x;

    float alpha = clamp(texel.a * vertexTint.a, 0.0, 0.98);
    float thickness = 0.0;
    if (surfaceMaterial == 1u) {
        // Oriented boundaries integrate the covered water segment up to the nearest opaque hit.
        thickness = (entering ? 1.0 : -1.0) * max(0.0, opaqueDistance - distance);
        vec3 normal = normalize(cross(dFdx(relativePosition), dFdy(relativePosition)));
        float grazing = 1.0 - abs(dot(normal, normalize(relativePosition)));
        alpha = entering ? 0.02 + 0.32 * pow(grazing, 5.0) : 0.0;
    } else if (alpha < 0.004) {
        discard;
    }

    // Accumulate optical depth to make transmittance independent of section draw order.
    // Weight the lit surface contribution by coverage and distance.
    float tau = -log(1.0 - alpha);
    float weight = tau / (1.0 + 0.0125 * distance / environment.y);
    opticalDepth = vec4(vec3(tau), thickness);
    scattering = vec4(albedo * illumination * weight, weight);
}
