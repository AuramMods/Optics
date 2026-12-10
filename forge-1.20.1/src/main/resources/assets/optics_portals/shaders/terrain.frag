#version 330 core

uniform usampler2D owners;
uniform sampler2D blockAtlas;
uniform uint viewId;

in vec4 vertexTint;
in vec2 textureUv;
in vec2 lightmap;
in vec3 worldNormal;
in vec3 viewNormal;
in float distanceToExit;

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
    if (distanceToExit > 0.0001 || texelFetch(owners, ivec2(gl_FragCoord.xy), 0).r != viewId) discard;
    vec4 texel = texture(blockAtlas, textureUv);
    if (texel.a < 0.1) discard;
    vec3 albedo = texel.rgb * vertexTint.rgb;
    vec2 normal = encodeNormal(normalize(worldNormal));
    packedTerrain = vec4(packChannels(albedo.r, normal.x), packChannels(albedo.g, normal.y),
        packChannels(albedo.b, lightmap.x), packChannels(lightmap.y, texel.a));
    specular = vec4(0.0, 0.02, 0.0, 0.0);
    normalAndAo = roundEven(clamp(vec4(normalize(viewNormal) * 0.5 + 0.5, 1.0 - vertexTint.a), 0.0, 1.0) * 255.0) / 255.0;
}
