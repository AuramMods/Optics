#version 330 core

uniform sampler2D blockAtlas;
in vec2 textureUv;

void main() {
    if (texture(blockAtlas, textureUv).a < 0.1) discard;
}
