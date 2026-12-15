#version 330 core

uniform sampler2D blockAtlas;
in vec2 textureUv;
in float vesselDistance;

void main() {
    if (vesselDistance < 0.0 || texture(blockAtlas, textureUv).a < 0.1) discard;
}
