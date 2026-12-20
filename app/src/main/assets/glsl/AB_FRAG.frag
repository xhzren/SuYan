#version 300 es
// Rouguang (MIT), adapted for native GLES coordinates and face-only masks.
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 o;
uniform sampler2D uMean;
uniform float uEps;
void main() {
  vec4 m = texture(uMean, vUv);
  float my = dot(m.rgb, vec3(0.299, 0.587, 0.114));
  float v = max(m.a - my * my, 0.0);
  float a = v / (v + uEps);
  o = vec4(m.rgb * (1.0 - a), a);
}