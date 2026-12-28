#version 300 es
// Compute low-resolution support for broad colour changes. Keep the two
// aligned masks separate even where two faces overlap.
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 o;
uniform sampler2D uMask, uFirst, uSecond;
uniform vec2 uSrcSize, uSpans;
uniform vec4 uEyes[2];

float support(sampler2D matte, vec4 eye, float span){
    if(span<=1.)return 1.;
    vec2 a=eye.zw;
    vec2 at=(vUv*uSrcSize-eye.xy)*mat2(a,vec2(-a.y,a.x))/span+vec2(.5,.40625);
    return texture(matte,at).r;
}
void main(){
    o=vec4(texture(uMask,vUv).rg,support(uFirst,uEyes[0],uSpans.x),
           support(uSecond,uEyes[1],uSpans.y));
}
