#version 150

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform vec4 ColorModulator;
uniform float PanoramaBlend;

in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;

void main() {
    // Blend the photographs before applying the vanilla jitter-pass alpha.
    vec4 color = mix(texture(Sampler0, texCoord0), texture(Sampler1, texCoord0), PanoramaBlend) * vertexColor;
    if (color.a < 0.1) discard;
    fragColor = color * ColorModulator;
}
