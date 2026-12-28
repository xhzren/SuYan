#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 o;
uniform sampler2D uSrc;
uniform int uChroma;
void main(){
    // Linear filtering samples the centre of each 2x2 block, clamped on odd edges.
    vec2 uv=uChroma==0?vUv:gl_FragCoord.xy*2.0/vec2(textureSize(uSrc,0));
    vec3 c=texture(uSrc,uv).rgb;
    float y=dot(c,vec3(0.2126,0.7152,0.0722));
    vec2 cbcr=(c.br-y)/vec2(1.8556,1.5748)+128.0/255.0;
    o=vec4(uChroma==0?vec2(y,0.0):cbcr,0.0,1.0);
}
