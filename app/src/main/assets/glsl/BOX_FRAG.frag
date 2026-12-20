#version 300 es
// Rouguang (MIT), adapted for native GLES coordinates and face-only masks.
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 o;
uniform sampler2D uTex;
uniform vec2 uDir;
void main() {
  vec4 s = vec4(0.0);
  for (int i = -6; i <= 6; i++) s += texture(uTex, vUv + uDir * float(i));
  o = s / 13.0;
}