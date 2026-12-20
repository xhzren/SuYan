#version 300 es
// The already decoded sharing frame is in top-left image coordinates.
// Only the optional caption pass reads this image. RGB detects scene cuts
// and alpha stores stroke flags. Face detection uses the original OES path.
precision highp float;
precision highp sampler2D;
uniform sampler2D uSrc;
uniform vec2 uStep;
in vec2 vUv;
out vec4 o;

float lum(vec3 c){return dot(c,vec3(.299,.587,.114));}
float high(vec3 c){return max(c.r,max(c.g,c.b));}
float low(vec3 c){return min(c.r,min(c.g,c.b));}
bool graphic(vec3 c){
    // Neutral whites, yellow type and saturated UI colours, excluding skin.
    return low(c)>.83 || (min(c.r,c.g)>.78 && c.b<.52) ||
           (high(c)>.78 && low(c)<.36 && (c.g<.32 || c.g>c.r || c.b>c.r));
}
void main(){
    vec2 d=.25*uStep;
    vec3 a=texture(uSrc,vUv+d).rgb, b=texture(uSrc,vUv-d).rgb;
    vec3 c=texture(uSrc,vUv+vec2(d.x,-d.y)).rgb;
    vec3 e=texture(uSrc,vUv+vec2(-d.x,d.y)).rgb;
    vec3 center=.25*(a+b+c+e);
    if(any(lessThanEqual(uStep*vec2(textureSize(uSrc,0)),vec2(2.))))
        center=texture(uSrc,vUv).rgb;
    float hi=max(lum(center),max(max(lum(a),lum(b)),max(lum(c),lum(e))));
    float lo=min(lum(center),min(min(lum(a),lum(b)),min(lum(c),lum(e))));
    vec2 x=vec2(uStep.x,0.),y=vec2(0.,uStep.y);
    vec3 l=texture(uSrc,vUv-x).rgb, r=texture(uSrc,vUv+x).rgb;
    vec3 t=texture(uSrc,vUv-y).rgb, u=texture(uSrc,vUv+y).rgb;
    float floorY=min(min(lum(l),lum(r)),min(lum(t),lum(u)));
    float light=hi-min(lo,floorY);
    float ridge=hi-min(max(lum(l),lum(r)),max(lum(t),lum(u)));
    float ink=max(min(lum(l),lum(r)),min(lum(t),lum(u)))-lo;
    float paper=max(max(lum(l),lum(r)),max(lum(t),lum(u)));
    float edge=high(max(max(abs(l-center),abs(r-center)),max(abs(t-center),abs(u-center))));
    bool marker=graphic(center)||graphic(a)||graphic(b)||graphic(c)||graphic(e);
    bool dark=lo<.095 && paper>.33;
    bool vivid=marker && high(center)-low(center)>.48 && edge>.25;
    bool solid=high(center)>.87 && low(center)<.31 &&
        (center.g<.22 || center.g>center.r || center.b>center.r);
    // Bit 0: high-contrast graphic edge. Bit 1: narrow stroke, either
    // polarity. Bit 2: high contrast or saturated contour.
    int flags=0;
    if((marker && (light>.23 || edge>.38)) || dark || vivid)flags+=1;
    if((marker && ridge>.20) || (lo<.18 && ink>.27))flags+=2;
    if((marker && light>.50) || vivid || (dark && paper-lo>.46))flags+=4;
    // A saturated interior can close a partially visible icon edge.
    if(solid)flags+=8;
    // A dim, straight progress bar needs continuity, not a bright outline.
    float across=high(max(abs(l-center),abs(r-center)));
    float down=high(max(abs(t-center),abs(u-center)));
    if(across<.025 && down>.125)flags+=16;
    if(down<.025 && across>.125)flags+=32;
    // Space adjacent codes four values apart to tolerate UNORM dithering.
    o=vec4(center,float(flags)*(4./255.));
}
