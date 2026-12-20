#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 color;
uniform sampler2D uFrame, uOriginal;
uniform vec4 uWindow;
uniform vec4 uDivider; // fraction, visible width, height, dp in surface pixels

void main() {
    vec2 pos=vec2(vUv.x,1.-vUv.y);
    vec2 uv=uWindow.xy+pos*uWindow.zw;
    float split=uDivider.x;
    if(split<0.){ color=texture(uFrame,uv); return; }
    vec3 c=pos.x<split ? texture(uOriginal,uv).rgb : texture(uFrame,uv).rgb;
    float dx=(pos.x-split)*uDivider.y;
    float dp=uDivider.w;
    // One thin screen-space rule and a small two-way grip below the centre.
    // At either end tuck the grip inside the image so it remains reachable.
    float line=1.-smoothstep(.48*dp,.48*dp+.85,abs(dx));
    c=mix(c,vec3(1.),line*.91);
    float gripX=clamp(split*uDivider.y,min(15.*dp,uDivider.y*.5),max(uDivider.y-15.*dp,uDivider.y*.5));
    vec2 pt=vec2(pos.x*uDivider.y-gripX,(pos.y-.68)*uDivider.z)/dp;
    float r=length(pt);
    if(r<13.){
        c=mix(c,vec3(.088,.072,.117),.69*(1.-smoothstep(11.5,12.,r)));
        float rim=1.-smoothstep(.32,.85,abs(r-11.8));
        float arrow=1.-smoothstep(.66,1.45,abs(abs(pt.x)+abs(pt.y)-6.1));
        c=mix(c,vec3(.99,.98,1.),max(.86*rim,arrow*(1.-smoothstep(3.2,4.2,abs(pt.y)))));
    }
    color=vec4(c,1.);
}
