#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform highp samplerExternalOES uVideo;
uniform mat4 uTransform;
uniform vec4 uSource;
uniform vec2 uFootprint;
in vec2 vUv;
out vec4 color;
vec4 sampleVideo(vec2 pos) {
   return texture(uVideo,(uTransform*vec4(pos.x,1.0-pos.y,0.0,1.0)).xy);
}
void main() {
   vec2 pos=uSource.xy+vUv*uSource.zw;
   if(uFootprint.x<=0.){ color=sampleVideo(pos); return; }
   // Only the small tracking image is prefiltered to tame subpixel shimmer.
   vec2 d=uFootprint*uSource.zw, e=vec2(d.x,-d.y);
   color=.25*(sampleVideo(pos+d)+sampleVideo(pos-d)+sampleVideo(pos+e)+sampleVideo(pos-e));
}
