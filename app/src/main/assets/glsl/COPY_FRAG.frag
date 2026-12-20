#version 300 es
// Rouguang (MIT), adapted for native GLES coordinates and face-only masks.
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 o;
uniform sampler2D uSrc;
void main() { o = vec4(texture(uSrc, vUv).rgb, 1.0); }