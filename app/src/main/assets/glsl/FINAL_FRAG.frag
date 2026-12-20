#version 300 es
// Guided reconstruction based on Rouguang (MIT). The portrait map is in
// decoded-frame pixels, with the origin at the top left.
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 o;
uniform sampler2D uSrc, uMean, uAB, uMask, uFine;
uniform vec4 uContent;
uniform vec2 uSrcSize, uOutTexel;
uniform float uSmooth, uLip, uWhiten, uRuddy, uSharpen, uSplit;
uniform int uFaceCount;
uniform vec4 uEyes[4], uPose[8];

float luma(vec3 c) { return dot(c, vec3(.299,.587,.114)); }
float skinProb(vec3 c) {
    float cb=.5+dot(c,vec3(-.168736,-.331264,.5));
    float cr=.5+dot(c,vec3(.5,-.418688,-.081312));
    float chroma=smoothstep(.22,.32,cb)*(1.-smoothstep(.485,.54,cb))
                *smoothstep(.49,.535,cr)*(1.-smoothstep(.68,.76,cr));
    return chroma*smoothstep(.10,.28,luma(c));
}
float soft(vec2 d) {
    float q=max(0.,1.-dot(d,d));
    return q*q;
}

void main(){
    vec3 original=texture(uSrc,vUv).rgb;
    o=vec4(original,1.);
    if(uSplit>=0. && vUv.x<uSplit){
        if(vUv.x>uSplit-max(uOutTexel.x,.0015))o=vec4(1.);
        return;
    }
    vec2 p=vUv*uSrcSize;
    vec2 lo=(vUv-uContent.xy)*uSrcSize;
    vec2 hi=(uContent.zw-vUv)*uSrcSize;
    if(min(min(lo.x,lo.y),min(hi.x,hi.y))<0.)return;

    // For each pixel use the closest face in normalized portrait coordinates.
    // Faces that overlap must never apply the same deformation twice.
    float best=4.,eye=0.,under=0.,nose=0.,zone=0.,size=1.,cheek=0.;
    vec2 delta=vec2(0.);
    for(int i=0;i<2;i++){
        if(i>=uFaceCount)break;
        vec4 origin=uPose[4*i], b=uPose[4*i+1], centres=uPose[4*i+2], power=uPose[4*i+3];
        vec2 axis=origin.zw;
        mat2 rot=mat2(axis,vec2(-axis.y,axis.x));
        vec2 q=(p-origin.xy)*rot/b.xy;
        vec2 rel=vec2(q.x,q.y-.26);
        float score=dot(rel,rel);
        if(score>best || abs(q.x)>.83 || q.y<-.82 || q.y>1.62)continue;
        best=score;
        size=b.x;
        zone=power.y;
        vec2 tip=(centres.xy-origin.xy)*rot/b.xy;
        vec2 mouth=(centres.zw-origin.xy)*rot/b.xy;
        float center=mix(tip.x,mouth.x,smoothstep(tip.y,max(tip.y+.02,mouth.y+.015),q.y));
        float x=q.x-center, y=q.y;
        float ax=abs(x);
        float fade=(1.-smoothstep(.43,.77,ax))*(1.-smoothstep(.95,1.55,y));
        float jaw=1.-smoothstep(.13,.47,ax);
        // A continuous taper around the cheek and jaw, with a gentle shortening
        // of the lower face. Keep the eye line and upper forehead anchored.
        float k=b.z*fade;
        float sx=(.070+.040*smoothstep(.03,.67,y)+.050*jaw*smoothstep(.27,.61,y));
        vec2 shift=vec2(x*sx*smoothstep(-.27,.10,y),
                        min(.116*max(0.,y),.096)*smoothstep(-.01,.43,y))*k;
        vec2 n=(q+shift-tip)*b.xy/b.x;
        float bridge=soft(n/vec2(.27,.26));
        shift.x+=n.x*.192*b.w*bridge;
        nose=soft((n-vec2(0.,.030))/vec2(.21,.10));
        cheek=soft(vec2((ax-.295)/.22,(y-.345)/.285));
        eye=0.;under=0.;
        vec2 local=shift*b.xy;
        for(int j=0;j<2;j++){
            vec4 e=uEyes[2*i+j];
            vec2 d=((p-e.xy)*rot+local)/e.z;
            float g=soft(d/vec2(.95,.68));
            float open=power.x*e.w;
            local-=e.z*d*vec2(.095,.192)*g*open;
            eye=max(eye,soft(d/vec2(.75,.37))*e.w);
            under=max(under,soft((d-vec2(0.,.32))/vec2(.73,.270)));
        }
        delta=rot*local;
    }
    if(zone<=0.)return;
    // Suppress movements towards a black strip while keeping its edge straight.
    vec2 border=mix(lo,hi,step(vec2(0.),delta));
    // A saturating displacement has bounded slope at the crop edge.
    delta*=border*inversesqrt(vec2(.25)+border*border+3.8*delta*delta);
    vec2 uv=clamp((p+delta)*uOutTexel,uContent.xy+.5*uOutTexel,uContent.zw-.5*uOutTexel);
    vec3 src=texture(uSrc,uv).rgb;
    vec3 mask=texture(uMask,uv).rgb;
    vec4 mean=texture(uMean,uv);
    vec4 fine=texture(uFine,uv);
    vec4 ab=texture(uAB,uv);
    vec3 base=ab.a*src+ab.rgb;
    float lum=luma(src), avg=luma(mean.rgb);
    float skin=skinProb(mean.rgb);
    float tissue=mask.r*mix(.25,1.,skin)*smoothstep(.12,.30,lum);
    float tone=mask.g*skin*smoothstep(.15,.40,lum);

    // Compact dark and red spots differ from both the local guide and its
    // surroundings. Avoid filling the nostrils, specular edges and eyelashes.
    float support=smoothstep(.34,.80,fine.a);
    vec3 closeMean=mix(mean.rgb,fine.rgb,support);
    float diff=lum-luma(closeMean);
    float red=(src.r-src.g)-(closeMean.r-closeMean.g);
    float spot=smoothstep(.023,.095,max(-diff,red))*(1.-nose)*support;
    float edge=smoothstep(.12,.25,abs(diff))*(1.-spot*skinProb(src));
    float keep=max(edge,nose*smoothstep(.022,.112,abs(diff)));
    float amount=clamp(uSmooth*1.035,0.,1.)*tissue*(1.-smoothstep(.86,.97,lum));
    float varLocal=max(0.,mean.a-avg*avg);
    float evenness=1.-smoothstep(.0015,.008,varLocal);
    vec3 clean=mix(base,mean.rgb,.35*evenness);
    clean=mix(clean,closeMean,.14*support+.72*spot);
    float protect=max(keep,eye);
    vec3 col=mix(src,clean,amount*(1.-.96*protect));
    // Soften peaks and retain a controlled fraction of natural pore texture.
    col+=amount*(1.-spot)*(1.-protect)*clamp(diff,-.05,.05)*.206;
    col-=amount*clamp(diff,0.,.10)*.135*(1.-protect);
    // Retain high-frequency detail of the brows, lashes, eyes and lip line.
    vec2 tx=vec2(uOutTexel.x,0.);
    vec2 ty=vec2(0.,uOutTexel.y);
    vec3 near4=(texture(uSrc,uv+tx).rgb+texture(uSrc,uv-tx).rgb+
                texture(uSrc,uv+ty).rgb+texture(uSrc,uv-ty).rgb)*.25;
    float mouthSkin=mask.b*smoothstep(.04,.16,src.r-src.g);
    col=mix(col,near4,mouthSkin*uSmooth*.46);
    col-=mouthSkin*uSmooth*(.026+clamp(diff,-.05,.16)*.35);
    float crisp=max(max(eye*zone,mask.b*.24),mask.g*(1.-mask.r)*.48);
    float high=clamp(lum-luma(near4),-.09,.09);
    col+=high*uSharpen*(1.80*crisp+.25*tissue*(1.-amount));
    float gleam=smoothstep(.19,.60,lum);
    col+=zone*eye*(uSharpen*.062+uWhiten*.033)*mix(-.18,1.,gleam);
    col+=under*amount*vec3(.020,.026,.027);
    float mid=clamp(4.*lum*(1.-lum),0.,1.);
    col+=tone*mid*uWhiten*vec3(.105,.193,.199);
    col+=tone*mid*cheek*uRuddy*vec3(.100,-.024,.038);
    float lip=mask.b*uLip*smoothstep(.10,.28,lum)*(1.-smoothstep(.65,.83,lum))
              *smoothstep(.025,.12,src.r-src.g);
    col+=lip*vec3(.056,-.060,-.048);
    o=vec4(clamp(col,0.,1.),1.);
}
