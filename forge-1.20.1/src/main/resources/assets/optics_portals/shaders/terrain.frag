#version 330 core

uniform usampler2D owners;
uniform sampler2D blockAtlas;
uniform sampler2D specularAtlas;
uniform int emissiveType;
flat in uint surfaceMaterial;
in float mappedEmission;
uniform sampler2D entryDepth;
uniform uint viewId;
uniform bool depthClip;
uniform bool captureGeometry;
uniform vec4 sourceCoordinates;

in vec4 vertexTint;
in vec2 textureUv;
in vec2 lightmap;
in vec3 worldNormal;
in vec3 viewNormal;
in float distanceToExit;
in float vesselDistance;

layout(location = 0) out vec4 packedTerrain;
layout(location = 1) out vec4 specular;
layout(location = 2) out vec4 normalAndAo;

float packChannels(float low, float high) {
    vec2 bytes = floor(clamp(vec2(low, high), 0.0, 1.0) * 255.0);
    return dot(bytes, vec2(1.0, 256.0)) / 65535.0;
}

vec2 encodeNormal(vec3 n) {
    vec2 oct = n.xy / dot(abs(n), vec3(1.0));
    if (n.z <= 0.0) {
        oct = (1.0 - abs(oct.yx)) * mix(vec2(-1.0), vec2(1.0), greaterThanEqual(oct, vec2(0.0)));
    }
    return oct * 0.5 + 0.5;
}

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    if (vesselDistance < 0.0 || distanceToExit > 0.0001 || (!captureGeometry && texelFetch(owners, pixel, 0).r != viewId)) discard;
    // A volume shows its destination only behind the surface where the ray enters it.
    if (depthClip) {
        ivec2 sourcePixel = captureGeometry ? ivec2(sourceCoordinates.xy + gl_FragCoord.xy * sourceCoordinates.zw) : pixel;
        if (gl_FragCoord.z <= texelFetch(entryDepth, sourcePixel, 0).r + 2.0 / 16777215.0) discard;
    }
    vec4 texel = texture(blockAtlas, textureUv);
    if (texel.a < 0.1) discard;
    vec3 albedo = texel.rgb * vertexTint.rgb;
    vec2 normal = encodeNormal(normalize(worldNormal));
    // Match AuramBliss's terrain material masks for emitters, grass and leaves.
    float mask = 1.0;
    if (surfaceMaterial == 2u) mask = 0.85;
    if (surfaceMaterial == 4u) mask = 0.60;
    if (surfaceMaterial == 5u) mask = 0.55;
    packedTerrain = vec4(packChannels(albedo.r, normal.x), packChannels(albedo.g, normal.y),
        packChannels(albedo.b, lightmap.x), packChannels(lightmap.y, mask));
    float emission = emissiveType == 1 ? mappedEmission : 0.0;
    if (emissiveType >= 2) {
        float pbr = texture(specularAtlas, textureUv).a;
        emission = emissiveType == 2 && pbr <= 0.0 ? mappedEmission : pbr;
    }
    specular = vec4(0.0, 0.02, 0.0, emission);
    normalAndAo = roundEven(clamp(vec4(normalize(viewNormal) * 0.5 + 0.5, 1.0 - vertexTint.a), 0.0, 1.0) * 255.0) / 255.0;
}
