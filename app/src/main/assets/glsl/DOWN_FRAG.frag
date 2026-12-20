#version 300 es
// Rouguang (MIT), adapted for native GLES coordinates and face-only masks.
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 o;
uniform sampler2D uSrc;
uniform vec2 uStep;
void main() {
  vec3 s = vec3(0.0);
  float s2 = 0.0;
  for (int j = -1; j <= 1; j++) {
    for (int i = -1; i <= 1; i++) {
      vec3 c = texture(uSrc, vUv + vec2(float(i), float(j)) * uStep).rgb;
      float y = dot(c, vec3(0.299, 0.587, 0.114));
      s += c;
      s2 += y * y;
    }
  }
  o = vec4(s / 9.0, s2 / 9.0);
}