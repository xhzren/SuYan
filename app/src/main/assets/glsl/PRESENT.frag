#version 300 es
precision highp float;
in vec2 vUv;
out vec4 color;
uniform sampler2D uFrame;
void main() { color=texture(uFrame, vec2(vUv.x,1.0-vUv.y)); }
