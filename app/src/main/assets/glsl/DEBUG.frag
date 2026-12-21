#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
in vec2 vUv;
in vec3 vTint;
out vec4 color;
uniform int uMode;
uniform vec4 uWindow;
uniform sampler2D uText, uMask, uSkin, uFrame, uOriginal;
uniform float uSplit;
uniform vec4 uOrigin;
uniform vec2 uResolution;
uniform vec2 uRole;
uniform int uLayers;

float light(vec2 p){
    // All four taps use the same side, even at the split divider.
    vec3 c=vUv.x<uSplit ? texture(uOriginal,p).rgb : texture(uFrame,p).rgb;
    return dot(c,vec3(.299,.587,.114));
}
void main(){
    // All modes use premultiplied alpha, including the Android text bitmap.
    if(uMode==0){color=texture(uText,vUv);return;}
    if(uMode==1){color=vec4(vTint,1.);return;}
    if(uMode==2){
        float d=length(gl_PointCoord-.5);
        float a=1.-smoothstep(.34,.5,d);
        color=vec4(vTint*a,a);
        return;
    }
    vec2 uv=uWindow.xy+vUv*uWindow.zw;
    vec3 mask=texture(uMask,uv).rgb;
    vec4 c=vec4(0.);
    if((uLayers&1)!=0){
        float a=.38*max(mask.r,mask.b);
        c=vec4(mix(vec3(.04,.83,1.),vec3(1.,.20,.55),mask.b)*a,a);
    }
    if((uLayers&2)!=0 && uRole.x>0.){
        vec2 axis=uOrigin.zw;
        vec2 at=(uv*uResolution-uOrigin.xy)*mat2(axis,vec2(-axis.y,axis.x))/uRole.x+vec2(.5,.40625);
        if(all(greaterThanEqual(at,vec2(0.))) && all(lessThanEqual(at,vec2(1.)))){
            float a=.49*uRole.y*texture(uSkin,at).r;
            c=mix(c,vec4(.36,1.,.16,1.),a);
        }
    }
    if((uLayers&4)!=0 && mask.g>0.){
        vec2 px=1./uResolution;
        vec2 diff=vec2(light(uv+vec2(px.x,0.))-light(uv-vec2(px.x,0.)),
                       light(uv+vec2(0.,px.y))-light(uv-vec2(0.,px.y)));
        c=mix(c,vec4(1.,.84,.32,1.),.9*mask.g*smoothstep(.05,.24,length(diff)));
    }
    color=c;
}
