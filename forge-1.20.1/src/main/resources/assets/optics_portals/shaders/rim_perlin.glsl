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

float rimOffset(vec2 position, float seed, float phase) {
    vec3 p = vec3(position * 3.2 + seed, phase);
    return clamp((perlin(p) * 0.7 + perlin(p * 2.19) * 0.3) * 1.6, -1.0, 1.0);
}
