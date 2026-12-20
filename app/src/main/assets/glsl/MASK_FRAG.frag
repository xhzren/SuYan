#version 300 es
// Rouguang (MIT), adapted for native GLES coordinates and face-only masks.
precision mediump float;
in vec3 vVal;
out vec4 o;
void main() { o = vec4(vVal, vVal.r); }