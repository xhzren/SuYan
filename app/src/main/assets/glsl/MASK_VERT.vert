#version 300 es
// Rouguang (MIT), adapted for native GLES coordinates and face-only masks.
in vec2 aPos;
in vec3 aVal;
out vec3 vVal;
void main() {
  vVal = aVal;
  gl_Position = vec4(aPos * 2.0 - 1.0, 0.0, 1.0);
}