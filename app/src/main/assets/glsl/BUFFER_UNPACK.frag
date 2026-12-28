#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 o;
uniform sampler2D uY;
uniform sampler2D uUV;
void main(){
    float y=texture(uY,vUv).r;
    vec2 uv=gl_FragCoord.xy*0.5/vec2(textureSize(uUV,0));
    vec2 br=(texture(uUV,uv).rg-128.0/255.0)*vec2(1.8556,1.5748)+y;
    float g=(y-dot(br,vec2(0.0722,0.2126)))/0.7152;
    o=vec4(br.y,g,br.x,1.0);
}
