#version 330 core

layout(location = 0) in vec3 position;

uniform mat4 viewProjection;
uniform vec3 origin;
uniform vec4 rotation;
uniform vec3 wisp; // world amplitude, animated phase, stable object seed
uniform float renderScale;
uniform vec2 jitter;

vec3 hash3(vec3 p) {
    return fract(sin(vec3(dot(p, vec3(127.1,311.7,74.7)), dot(p,vec3(269.5,183.3,246.1)),
                          dot(p,vec3(113.5,271.9,124.6)))) * 43758.5453) * 2.0 - 1.0;
}

vec3 displacement(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f*f*(3.0 - 2.0*f);
    return mix(mix(mix(hash3(i),hash3(i+vec3(1,0,0)),f.x),mix(hash3(i+vec3(0,1,0)),hash3(i+vec3(1,1,0)),f.x),f.y),
               mix(mix(hash3(i+vec3(0,0,1)),hash3(i+vec3(1,0,1)),f.x),mix(hash3(i+vec3(0,1,1)),hash3(i+vec3(1,1,1)),f.x),f.y),f.z);
}

void main() {
    vec3 local = position;
    if (wisp.x > 0.0) local += wisp.x * displacement(position * 2.7 + vec3(wisp.z, wisp.y, -wisp.y*0.4));
    vec3 v = local + 2.0 * cross(rotation.xyz, cross(rotation.xyz, local) + rotation.w * local);
    gl_Position = viewProjection * vec4(origin + v, 1.0);
    gl_Position.xy = gl_Position.xy * renderScale + (renderScale - 1.0 + jitter) * gl_Position.w;
}
