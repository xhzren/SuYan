#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform highp samplerExternalOES uVideo;
uniform mat4 uTransform;
uniform vec4 uSource;
in vec2 vUv;
out vec4 color;
void main() {
   vec2 pos=uSource.xy+vUv*uSource.zw;
   color=texture(uVideo,(uTransform*vec4(pos.x,1.0-pos.y,0.0,1.0)).xy);
}
