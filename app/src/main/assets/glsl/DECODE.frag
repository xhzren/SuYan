#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform highp samplerExternalOES uVideo;
uniform mat4 uTransform;
in vec2 vUv;
out vec4 color;
void main() {
   color=texture(uVideo,(uTransform*vec4(vUv.x,1.0-vUv.y,0.0,1.0)).xy);
}
