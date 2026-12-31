#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 color;
uniform sampler2D uFrame, uOriginal;
uniform vec4 uWindow;
uniform vec4 uDivider; // fraction, visible width, height, dp in surface pixels

uniform sampler2D uFaceMask;
uniform float uUpscale;
uniform vec2 uPreviewStep;
uniform bool uHideGrip;
float luminance(vec2 p){
    return dot(texture(uFrame,p).rgb,vec3(.299,.587,.114));
}
float unit(float x,float b){return max(0.,x+b)-max(0.,-x+b);}
// The axis halves must have the same sampling footprint when a full
// resolution projection is reduced into a small preview.
vec3 preview(sampler2D frame,vec2 p){
    vec2 d=uPreviewStep, e=vec2(d.x,-d.y);
    return .25*(texture(frame,p+d).rgb+texture(frame,p-d).rgb+
                texture(frame,p+e).rgb+texture(frame,p-e).rgb);
}
vec3 enhanced(vec2 p){
    if(uPreviewStep.x>0.)return preview(uFrame,p);
    vec3 src=texture(uFrame,p).rgb;
    if(uUpscale<=0.)return src;
    float weight=texture(uFaceMask,p).g*uUpscale;
    if(weight<=.001)return src;
    vec2 t=1./vec2(textureSize(uFrame,0));
    vec2 x=vec2(t.x,0.),y=vec2(0.,t.y);
    vec4 d=2.*dot(src,vec3(.299,.587,.114))
        -vec4(luminance(p-t),luminance(p-y),luminance(p+x-y),luminance(p-x))
        -vec4(luminance(p+t),luminance(p+y),luminance(p-x+y),luminance(p+x));
    // 2x residual net trained by tools/train_detail.py on synthetic edges.
    float value=0.;
    value+=-0.1044799*unit(dot(d,vec4(-0.4194938,0.2355286,0.3295869,-0.8103832)),0.0666369);
    value+=-0.2435646*unit(dot(d,vec4(0.1448782,-1.1135376,-0.0778010,-0.8770162)),0.0651907);
    value+=-0.2860056*unit(dot(d,vec4(-0.0225392,-0.7537467,-0.1195368,0.2754845)),-0.0381170);
    value+=0.1456014*unit(dot(d,vec4(-0.2508290,-0.2816075,-0.2068553,0.2461200)),-0.1832719);
    value+=-0.2384402*unit(dot(d,vec4(-0.5014804,0.8644223,-0.2716936,-0.4834871)),-0.0805073);
    value+=-0.1642690*unit(dot(d,vec4(0.6920520,-0.2686364,0.5690598,-0.0431044)),0.0371036);
    value+=-0.0731262*unit(dot(d,vec4(0.2279225,0.0948884,0.5324926,0.3240713)),-0.0495282);
    value+=-0.2039742*unit(dot(d,vec4(0.0369686,0.0950480,-0.3248189,0.7069724)),-0.0764656);
    return clamp(src+weight*clamp(value,-.05,.05),0.,1.);
}

void main() {
    vec2 pos=vec2(vUv.x,1.-vUv.y);
    vec2 uv=uWindow.xy+pos*uWindow.zw;
    float split=uDivider.x;
    if(split<0.){ color=vec4(enhanced(uv),1.); return; }
    vec3 c;
    if(pos.x<split)c=uPreviewStep.x>0. ? preview(uOriginal,uv) : texture(uOriginal,uv).rgb;
    else c=enhanced(uv);
    float dx=(pos.x-split)*uDivider.y;
    float dp=uDivider.w;
    // One thin screen-space rule and a small two-way grip below the centre.
    // At either end tuck the grip inside the image so it remains reachable.
    float line=1.-smoothstep(.48*dp,.48*dp+.85,abs(dx));
    c=mix(c,vec3(1.),line*.91);
    if(uHideGrip){color=vec4(c,1.);return;}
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
