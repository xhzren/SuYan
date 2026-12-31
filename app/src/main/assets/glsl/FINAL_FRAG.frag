#version 300 es
// Guided reconstruction based on Rouguang (MIT). The portrait map is in
// decoded-frame pixels, with the origin at the top left.
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 o;
uniform sampler2D uSrc, uMean, uAB, uMask, uFine, uSupport, uWarm;
uniform vec4 uContent;
uniform sampler2D uWhitenLut;
uniform float uChromaMix;
uniform int uWhitenTone; // 0 natural, 1 cool, 2 pink, 3 original
uniform vec4 uComplexion; // warm hue and confidence, one pair per track
uniform vec4 uOcclusion[2]; // broad, time-filtered left/right cheek, chin, forehead
uniform sampler2D uRoleSkin, uExtraSkin;
uniform vec4 uSkin; // crop span and age weight for each unrestricted track
uniform vec2 uRole; // aligned crop width in pixels, temporal reliability
uniform vec4 uOtherFace; // non-selected face centre and half extents in source UV
uniform float uOtherWeight;
uniform vec2 uSrcSize, uOutTexel;
uniform float uSmooth, uLip, uWhiten, uRuddy, uSharpen;
uniform bool uExtended, uWhiteningOnly, uVerifiedPatch;
uniform int uEnhance;
uniform vec4 uAdaptive[4]; // shape gains, then pose and mouth aperture
uniform vec4 uLowerFace[2]; // lateral cheek centre, jaw centre, jaw half-span, chin
bool enabled(int flag){return (uEnhance & flag)!=0;}
uniform vec4 uAdjust[6], uFeatures[4];
uniform int uFaceCount, uEyeStyle, uLipStyle, uBlushStyle, uContourStyle;
const int CORAL=1, GRAPEFRUIT=2, ROSE=3, ORANGE=4, VINTAGE=5;
const int DAILY=1, TANGERINE=2, FLORAL=3, CHIC=4, FROST=5;
const int NATURAL=1, SCULPT=2, GLOW=3, VFACE=4, YOUTH=5;
const int CLASSIC=1, ICE=2, MOCHA=3, MANHWA=4;
uniform vec4 uEyes[4], uPose[8], uLids[4];

float luma(vec3 c) { return dot(c, vec3(.299,.587,.114)); }
vec3 naturalLift(vec3 c){
    vec3 grid=c*32.;
    float slice=floor(grid.b);
    vec2 p=(grid.rg+vec2(33.*slice,0.)+.5)/vec2(1089.,33.);
    vec3 a=texture(uWhitenLut,p).rgb;
    vec3 b=texture(uWhitenLut,p+vec2(1./33.,0.)).rgb;
    return .2*mix(a,b,fract(grid.b));
}

// Compare colour directions, never spatial distance to a moving contour.
// A second person can supply a second valid hue. Weak samples decay to
// the fixed response, without suppressing the other person's skin.
float complexionWeight(float hue){
    vec2 confidence=uComplexion.yw;
    vec2 distanceToSkin=abs(vec2(hue)-uComplexion.xz);
    vec2 match=confidence*(1.-smoothstep(vec2(.145),vec2(.355),distanceToSkin));
    float reject=max(confidence.x,confidence.y)-max(match.x,match.y);
    return 1.-.72*reject;
}

// The response is the product of a local chroma weight, a low frequency
// colour field and three tone curves. No tracked outline in this calculation.
vec3 whitening(vec3 c, vec2 uv) {
    if(uWhiten<=0. || c.r<=c.b)return vec3(0.);
    float y=luma(c);
    vec3 ring=c;
    if(y<.42 || uChromaMix>0.){
        vec2 d=1.5*uOutTexel;
        ring=.25*(texture(uSrc,uv+d).rgb+texture(uSrc,uv-d).rgb
                 +texture(uSrc,uv+vec2(d.x,-d.y)).rgb+texture(uSrc,uv+vec2(-d.x,d.y)).rgb);
    }
    // Estimate only the colour weight from nearby similar pixels. Keep
    // the central luminance, LUT input and output detail at full resolution.
    vec3 sampleColor=c;
    if(uChromaMix>0.){
        vec3 delta=ring-c;
        float similarity=1.-smoothstep(.025,.105,max(max(abs(delta.r),abs(delta.g)),abs(delta.b)));
        sampleColor+=uChromaMix*similarity*(delta-luma(delta));
    }
    float rg=sampleColor.r-sampleColor.g, gb=sampleColor.g-sampleColor.b;
    float span=sampleColor.r-sampleColor.b;
    float warmth=span-.17*(sampleColor.r-.41);
    float weight=smoothstep(-.02,.231,warmth)*smoothstep(-.032,.106,rg)
                *smoothstep(-.176,.151,gb)*smoothstep(.0,.055,span)
                *(1.-smoothstep(.35,.57,rg))*(1.-smoothstep(.20,.44,gb));
    if(weight<=0.)return vec3(0.);
    float field=smoothstep(0.,1.,texture(uWarm,uv).r);
    weight*=mix(.18,1.,field);
    // Protect narrow dark lines (frames of glasses, lashes) without
    // masking out broad areas of darker skin.
    if(y<.42){
        weight*=1.-smoothstep(.045,.205,luma(ring)-y)*(1.-smoothstep(.32,.42,y));
    }
    if(uWhitenTone!=3){
        // Broaden the response on well-lit skin, while rejecting low-red
        // yellow backgrounds and preserving the soft low-frequency support.
        float hue=rg/max(.045,span);
        float open=smoothstep(.53,.76,y);
        float skin=smoothstep(.025,.20,span)*smoothstep(.015,.12,rg)
                  *smoothstep(-.084,.040,gb)*(1.-smoothstep(.34,.54,rg))
                  *(1.-smoothstep(.18,.41,gb));
        weight=mix(weight,skin*mix(.33,1.,field),open);
        weight*=mix(.14,1.,smoothstep(.24,.535,hue))*complexionWeight(hue);
        vec3 lift=naturalLift(c);
        if(uWhitenTone==1)lift*=vec3(.52,1.44,2.04);
        if(uWhitenTone==2)lift*=vec3(mix(1.28,2.36,open),1.50,1.56);
        // A soft shoulder protects both highlights and fine bright texture.
        vec3 room=max(vec3(.001),1.-c);
        lift=min(lift,room*.68);
        return uWhiten*weight*lift;
    }
    // Midtones respond most. Bound the fitted slopes outside the observed
    // range and reserve headroom in the highlights.
    vec3 t=clamp(c-.45,-.4,.18);
    vec3 gain=vec3(.098,.113,.118)+t*(vec3(-.068,0.,-.136)+t*vec3(.014,.243,-.587));
    return uWhiten*weight*4.*c*(1.-c)*gain*(1.-smoothstep(vec3(.72),vec3(.98),c));
}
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

// Work in source eye widths after the inverse warp. The corner heights set
// the slope of each lid, while the two midpoints follow blinks independently.
vec3 lidMakeup(vec2 d, vec4 lids, float outward, float width) {
    float opening=lids.y-lids.w;
    float fade=smoothstep(.045,.19,opening)*smoothstep(6.,18.,width);
    if(fade<=0. || abs(d.x)>.76 || abs(d.y)>.65)return vec3(0.);
    float t=clamp(2.*d.x,-1.,1.);
    float slope=.5*(lids.z-lids.x)*t;
    vec2 edges=mix(lids.wy,vec2(.5*(lids.x+lids.z)),t*t)+slope;
    float x=d.x*outward;
    float top=d.y-edges.x;
    float bottom=d.y-edges.y;
    // Taper the brown liner towards the nose and lift the outer tip.
    float wing=max(0.,x-.5);
    float feather=max(.052,1.45/width);
    float liner=soft(vec2((x-.17)/.52,(top+.022+.48*wing)/feather));
    if(uEyeStyle==ICE){
        // A translucent pink wash and a cool highlight just below the lashes.
        float wash=soft(vec2((x-.08)/.64,(top+.115)/.18));
        float pearl=soft(vec2((x+.09)/.39,(bottom-.068)/max(.06,feather)));
        float inner=soft(vec2((x+.40)/.145,(bottom-.02)/.095));
        return fade*(wash*vec3(.079,-.041,.004)-liner*vec3(.136,.167,.151)
                    +pearl*vec3(.110,.114,.142)+inner*vec3(.127,.128,.143));
    }
    if(uEyeStyle==MOCHA){
        // Warm brown crease, deeper outer corner and a soft lower lash line.
        float crease=soft(vec2((x-.07)/.60,(top+.126)/.188));
        float outer=soft(vec2((x-.38)/.30,(top+.055)/.185));
        float lower=soft(vec2((x-.21)/.40,(bottom-.043)/.092));
        return -fade*(crease*vec3(.096,.150,.174)+outer*vec3(.132,.182,.189)
                      +lower*vec3(.082,.123,.136)+liner*vec3(.29,.318,.314));
    }
    float peach=soft(vec2((x-.08)/.63,(top+.105)/.19))
              +.72*soft(vec2((x-.18)/.55,(bottom-.088)/.135));
    float gleam=soft(vec2((x+.035)/.36,(bottom-.068)/max(.057,feather)));
    return fade*(peach*vec3(.050,-.104,-.086)-liner*vec3(.29,.36,.33)
                 +gleam*vec3(.118,.090,.079));
}

// Position in the eye-aligned face frame. n is relative to the measured
// nose tip in face widths, y runs from the eye line (0) to the chin (1).
float blushMask(float ax, float y, vec2 n, float cheek, float front) {
    if(uBlushStyle==DAILY)return cheek;
    if(uBlushStyle==CHIC)
        return soft(vec2((ax-.315)/.205,(y-.30+.63*(ax-.315))/.167));
    if(uBlushStyle==TANGERINE)
        return front*soft(vec2((ax-.305)/.262,(y-.251+.18*(ax-.305))/.178));
    if(uBlushStyle==FLORAL)
        return front*soft(vec2((ax-.328+.17*(y-.32))/.205,(y-.32)/.335));
    if(uBlushStyle==FROST){
        float apple=soft(vec2((ax-.248)/.264,(y-.268)/.258));
        float tip=soft(n/vec2(.119,.090));
        float chin=soft(vec2(ax/.155,(y-.84)/.142));
        return front*max(apple,max(.82*tip,.49*chin));
    }
    return 0.;
}

vec3 blushColor(){
    if(uBlushStyle==DAILY)return vec3(.077,-.039,.012);
    if(uBlushStyle==CHIC)return vec3(.058,-.035,-.044);
    if(uBlushStyle==TANGERINE)return vec3(.053,-.037,-.079);
    if(uBlushStyle==FLORAL)return vec3(.055,-.061,.020);
    if(uBlushStyle==FROST)return vec3(.066,-.079,-.052);
    return vec3(0.);
}

float contourLight(float ax, float y, vec2 n, float ridge, float cheek, float front) {
    float side=soft(vec2((ax-.374)/.205,(y-.29)/.55));
    if(uContourStyle==NATURAL)return ridge*.061+cheek*.023-side*.052;
    if(uContourStyle==YOUTH)return ridge*.032+cheek*.038-side*.068;
    if(uContourStyle==VFACE){
        float jawLine=.404-.34*smoothstep(.38,1.06,y);
        float jaw=soft(vec2((ax-jawLine)/.166,(y-.59)/.42));
        return ridge*.065+cheek*.027-side*.050-jaw*.107;
    }
    if(uContourStyle==SCULPT || uContourStyle==GLOW){
        float arch=soft(vec2((ax-.146)/.162,(y+.118+.39*(ax-.146))/.123));
        float flank=soft(vec2((abs(n.x)-.072)/.063,(n.y+.139)/.244));
        float base=soft((n-vec2(0.,.046))/vec2(.158,.068));
        float temples=soft(vec2((ax-.413)/.186,(y+.045)/.414));
        if(uContourStyle==SCULPT){
            // A heavier brow and two distinct shadows along the nose.
            float hollow=soft(vec2((ax-.344)/.179,(y-.466+.73*(ax-.344))/.232));
            return front*(.031*ridge+.014*cheek-.085*arch-.072*flank-.069*base
                         -.063*temples-.067*hollow-.045*side);
        }
        // Cool light along the high points, with a softer transition at the jaw.
        float brow=soft(vec2(ax/.263,(y+.282)/.226));
        float high=soft(vec2((ax-.235)/.24,(y-.227+.41*(ax-.235))/.198));
        float chin=soft(vec2(ax/.162,(y-.845)/.139));
        float jaw=soft(vec2((ax-.29)/.172,(y-.665)/.316));
        return front*(.072*ridge+.060*brow+.085*high+.065*chin
                     -.035*flank-.032*arch-.057*jaw-.035*temples);
    }
    return 0.;
}

vec3 lipColor(float lum){
    if(uLipStyle==CORAL)return vec3(lum*.92)+vec3(.278,-.074,-.054);
    if(uLipStyle==GRAPEFRUIT)return vec3(lum*.89)+vec3(.296,-.068,-.104);
    if(uLipStyle==ROSE)return vec3(lum*.91)+vec3(.194,-.051,-.018);
    if(uLipStyle==ORANGE)return vec3(lum*.90)+vec3(.304,-.042,-.151);
    if(uLipStyle==VINTAGE)return vec3(lum*.72)+vec3(.278,-.151,-.103);
    return vec3(0.);
}

// Protect the other detected person without tracing the selected jaw.
float otherFaceGuard(vec2 uv){
    if(uOtherWeight<=0.)return 1.;
    vec2 d=abs(uv-uOtherFace.xy)/max(uOtherFace.zw,uOutTexel);
    float outside=length(max(d-1.14,vec2(0.)));
    return mix(1.,smoothstep(0.,.50,outside),uOtherWeight);
}

// Inverse map for the small-face slider. The two cheeks move towards
// the midline while the vertical displacement grows below the eyes.
// All coordinates follow head roll. The outline controls the smooth
// support, never a hard edge in the segmentation texture.
vec2 smallFace(vec2 q,float noseX,vec4 outline){
    float y=q.y;
    float jaw=smoothstep(.12,.70,y);
    float chin=smoothstep(.63,1.11,y);
    float mid=mix(outline.x,outline.y,jaw);
    float axis=mix(mid,outline.w,chin);
    float span=.50+(outline.z-.40)*jaw;
    float side=abs(q.x-axis)/span;
    float radius=length(vec2(side,max(0.,y-.12)*1.10));
    float support=(1.-smoothstep(.96,1.55,radius))*
                  (1.-smoothstep(.69,.82,abs(q.x)))*(1.-smoothstep(1.36,1.55,y));
    if(uRole.x>0.)support*=1.-smoothstep(1.04,1.36,radius);

    // At eye height only the outer temples participate. Leave brows,
    // eye centres and the bridge anchored even at maximum strength.
    float rim=smoothstep(.32,.51,abs(q.x-.32*outline.x));
    float squeeze=mix(.56*rim*smoothstep(-.34,.32,y),1.,smoothstep(.15,.63,y));
    float pivot=mix(clamp(.5*noseX,-.07,.07),.18*mid,smoothstep(.10,.32,abs(q.x)));
    float dx=q.x-mix(pivot,.12*outline.w,chin);
    float lift=.059*max(0.,y-.15)*smoothstep(.06,.55,y);
    lift=mix(lift,.048,smoothstep(.86,1.08,y));
    lift*=1.-.52*smoothstep(.54,1.25,side);
    return support*vec2(.067*dx*squeeze,lift);
}

// Early exits here skip only the local adjustments. Return the very same
// source sample and UV to the common colour pass, even behind an occluder.
vec3 localBeauty(vec2 lo, vec2 hi, inout vec2 uv, inout vec3 src){
    vec2 p=vUv*uSrcSize;
    // For each pixel use the closest face in normalized portrait coordinates.
    // Faces that overlap must never apply the same deformation twice.
    float relief=0.,glint=0.;
    // A negative mouth width marks an isolated five-point skin mask.
    // Do not estimate makeup, facial lighting or an inverse warp from it.
    bool profileSkin=uFaceCount==1 && uPose[3].w<0.;
    int owner=0;
    float best=4.,eye=0.,under=0.,nose=0.,zone=0.,size=1.,cheek=0.;
    vec2 delta=vec2(0.);
    float blushZone=0.,contour=0.,visible=1.,forehead=0.;
    float fold=0.,ridge=0.,shadow=0.,teeth=0.;
    vec4 shape=uAdjust[0], head=uAdjust[1], eyesNose=uAdjust[2], lips=uAdjust[3], tint=uAdjust[4];
    vec2 makeup=uAdjust[5].xy;
    float nativeCurve=uAdjust[5].z;
    // Finish.palette is an unscaled ID, even for an edited look.
    float palette=uAdjust[5].w;
    float natural=min(1.,palette);
    bool followsLids=uEyeStyle==ICE || uEyeStyle==MOCHA || uEyeStyle==MANHWA;
    vec3 eyePaint=vec3(0.);
    for(int i=0;i<2;i++){
        if(i>=uFaceCount)break;
        vec4 origin=uPose[4*i], b=uPose[4*i+1], centres=uPose[4*i+2], power=uPose[4*i+3];
        if(profileSkin){
            size=b.x;zone=power.y;
            break;
        }
        vec2 axis=origin.zw;
        mat2 rot=mat2(axis,vec2(-axis.y,axis.x));
        vec2 q=(p-origin.xy)*rot/b.xy;
        vec2 rel=vec2(q.x,q.y-.26);
        float score=dot(rel,rel);
        if(score>best || abs(q.x)>.83 || q.y<-1.12 || q.y>1.62)continue;
        best=score;owner=i;
        vec4 gains=enabled(16|64)?uAdaptive[2*i]:vec4(1.);
        vec4 view=uAdaptive[2*i+1];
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
        float k=b.z*fade*gains.x;
        float sx=(.070+.040*smoothstep(.03,.67,y)+.050*jaw*smoothstep(.27,.61,y));
        vec2 shift=vec2(x*sx*smoothstep(-.27,.10,y),
                        min(.116*max(0.,y),.096)*smoothstep(-.01,.43,y))*k;
        // Keep more fullness above the jaw for the natural slimming mode.
        shift.x*=1.-natural*.25*(1.-smoothstep(.25,.66,y));
        // All warps are inverse maps. Compose them before sampling the masks
        // so the colour, teeth and make-up follow the same features.
        float front=power.z;
        vec2 lower=vec2(0.);
        if(uExtended){
            vec2 bone=vec2(ax-.40,y-.21);
            vec2 angle=vec2(ax-.345,y-.67);
            float faceFade=fade*smoothstep(-.78,-.28,y);
            float horizontal=mix(gains.x,gains.y,smoothstep(.30,.70,y));
            float compact=x*(.092*shape.y+.114*shape.z*soft(bone/vec2(.26,.38))
                                          +.168*shape.w*soft(angle/vec2(.26,.45)));
            shift.x+=front*faceFade*(compact*horizontal);
            if(shape.x>0.){
                lower=smallFace(q,tip.x,uLowerFace[i]);
                lower.x*=horizontal;
                if(enabled(64))lower.y*=1.-.24*smoothstep(.24,.72,view.w);
                if(uFaceCount==2){
                    // Both inverse maps must reach zero at the ownership
                    // boundary, or adjacent cheeks pull the same pixels apart.
                    int other=4*(1-i);
                    vec4 peer=uPose[other];
                    vec2 span=uPose[other+1].xy;
                    mat2 basis=mat2(peer.zw,vec2(-peer.w,peer.z));
                    vec2 d=(p-peer.xy)*basis/span-vec2(0.,.26);
                    float gap=(dot(d,d)-score)*min(1.,span.x/b.x);
                    lower*=smoothstep(0.,.40,gap);
                }
                lower*=front*shape.x;
            }
            // Smaller head with a smooth falloff into hair and neck.
            float halo=(1.-smoothstep(.44,.79,abs(q.x)))*(1.-smoothstep(.66,1.08,abs(y-.24)));
            halo*=smoothstep(-.82,-.60,y);
            shift+=front*head.x*.142*halo*vec2(q.x,y+.035);
            shift.y+=front*head.y*.073*soft(vec2(q.x/.60,(y+.45)/.36));
        }
        // The compressed cheek is on the side towards which the nose
        // points. Work along the eye line so roll does not swap sides.
        if(enabled(64)){
            float away=smoothstep(.32,.94,abs(view.x))*smoothstep(-.07,.27,q.x*view.x);
            float nod=smoothstep(.30,.94,view.y)*smoothstep(.17,.83,y);
            vec2 guard=vec2(1.-.40*away,1.-.38*nod);
            shift*=guard;
            lower*=guard;
        }
        // Colour can reach the top of the skin mesh without expanding
        // the selected role's warp or drawing outside the tracked temples.
        forehead=(1.-smoothstep(-.37,-.17,y))*
            (1.-smoothstep(.65,1.,length(vec2(q.x/.48,(y+.42)/.70))));
        float featureGain=1.;
        if(uRole.x>0.){
            // A steep or delayed skin edge can reverse the sampling order
            // when multiplied into a large displacement. Anchor the falloff
            // to the tracked eye line and chin, independent of segmentation.
            float radius=length(vec2(q.x*1.93,(q.y-.17)*1.15));
            if(radius>=1.10 && forehead<=0. && shape.x<=0.)return src;
            float taper=1.-smoothstep(.54,1.10,radius);
            // Smoothly cap the combined face/head shift at 1/8 of a face
            // unit before tapering. Compose local features on this new map.
            shift*=taper*inversesqrt(1.+64.*dot(shift,shift));
            // The measured jaw has its own falloff. Applying the fixed
            // head ellipse twice would erase the lift at the chin. Reserve
            // room for other edits and protect the non-selected face.
            if(shape.x>0.)lower*=max(0.,1.-8.*length(shift))*otherFaceGuard(vUv);
            featureGain=1.-smoothstep(.72,1.10,radius);
            front*=featureGain;
            // Keep the outer hair and neck neutral even without a matte.
            visible=max(featureGain,forehead);
        }
        shift+=lower;
        vec2 n=(q+shift-tip)*b.xy/b.x;
        float bridge=soft(n/vec2(.27,.26));
        shift.x+=n.x*.192*b.w*bridge*featureGain*gains.w;
        nose=soft((n-vec2(0.,.030))/vec2(.21,.10));
        cheek=soft(vec2((ax-.295)/.22,(y-.345)/.285));
        if(natural>0.)cheek=soft(vec2((ax-.275)/.235,(y-.308)/.25));
        relief=0.;glint=0.;
        if(enabled(2)){
            // Approximate an ellipsoid in the rolling eye frame. Tilt the
            // key light with yaw/pitch and feather into the real skin mask.
            vec2 plane=vec2(q.x*1.78,(y-.22)*1.24);
            vec3 normal=normalize(vec3(plane,sqrt(max(.04,1.-dot(plane,plane)))));
            vec3 key=normalize(vec3(.32*view.x,-.31+.20*view.y,1.));
            float broad=clamp(dot(normal,key)-.62,-.36,.34);
            float apple=soft(vec2((ax-.239)/.208,(y-.266)/.241));
            float bridgeLight=soft((n+vec2(0.,.103))/vec2(.071,.227));
            float chin=soft(vec2(ax/.178,(y-.85)/.132));
            relief=(.090*broad+.043*apple+.040*bridgeLight+.022*chin)
                   *mix(.48,1.,view.z)*(1.-smoothstep(.42,.54,abs(q.x)));
        }
        eye=0.;under=0.;shadow=0.;eyePaint=vec3(0.);
        vec4 iris=uFeatures[2*i], aperture=uFeatures[2*i+1];
        if(uExtended){
            float wing=soft(vec2((abs(n.x)-.092)/.114,(n.y-.022)/.102));
            ridge=soft((n+vec2(0.,.125))/vec2(.070,.21));
            float noseSide=soft((n+vec2(0.,.125))/vec2(.157,.22));
            shift.x+=front*gains.w*n.x*(.280*eyesNose.z*wing+.235*eyesNose.w*noseSide);
            float seam=abs(n.x)-.113-clamp(n.y,0.,.32)*.37;
            fold=soft(vec2(seam/.096,(n.y-.151)/.213));
            // Use the same cheek anchor for a selected cosmetic across base palettes.
            float apple=soft(vec2((ax-.275)/.235,(y-.308)/.25));
            if(tint.w>0.)blushZone=blushMask(ax,y,n,apple,front);
            if(makeup.y>0.)contour=contourLight(ax,y,n,ridge,apple,front);
            // Keep the mouth transformation local to the measured lip width.
            float span=clamp(power.w,.17*b.x,.64*b.x);
            vec2 m=(q+shift-mouth)*b.xy/span;
            float corners=soft(vec2((abs(m.x)-.45)/.33,m.y/.29));
            float oral=soft(m/vec2(.92,.57));
            vec2 move=-m*oral*vec2(.24*lips.w+.19*lips.y,.31*lips.y);
            move.y+=.071*lips.x*corners+.121*lips.z*oral;
            float upper=(aperture.y*.5+aperture.z*.80)/span;
            move.y+=tint.x*.079*soft(vec2(m.x/.49,(m.y+upper)/.16));
            shift+=front*move*span/b.xy;
            vec2 gap=(q+shift-mouth)*b.xy/max(vec2(1.),aperture.xy*.56);
            teeth=(1.-smoothstep(.58,1.,dot(gap,gap)))*smoothstep(.022,.085,aperture.y/span);
        }
        vec2 local=shift*b.xy;
        for(int j=0;j<2;j++){
            vec4 e=uEyes[2*i+j];
            vec2 d=((p-e.xy)*rot+local)/e.z;
            float g=soft(d/vec2(.95,.68));
            float trust=1.;
            if(enabled(64)){
                // Evaluate each eye separately. Cropping one eye must not
                // suppress the other eye or turn off the skin pass.
                vec2 room=min(e.xy-uContent.xy*uSrcSize,uContent.zw*uSrcSize-e.xy);
                float edge=smoothstep(-.16,.53,min(room.x,room.y)/e.z);
                float farSide=smoothstep(.38,.98,j==0?-view.x:view.x);
                trust=edge*(1.-.66*farSide);
            }
            float open=power.x*e.w*featureGain*gains.z*trust;
            if(enabled(64))open*=smoothstep(.15,.58,e.w);
            local-=e.z*d*mix(vec2(.095,.192),vec2(.148,.220),natural)*g*open;
            if(uExtended){
                vec2 centre=j==0?iris.xy:iris.zw;
                vec2 v=((p-centre)*rot+local)/e.z;
                float lid=soft((d-vec2(0.,.16))/vec2(.67,.27));
                local-=e.z*e.w*front*trust*(.39*head.w*v*soft(v/vec2(.33,.25))
                                       +vec2(0.,.111*eyesNose.x*lid));
                if(followsLids){
                    if(makeup.x>0.){
                        vec2 mapped=((p-e.xy)*rot+local)/e.z;
                        eyePaint+=front*trust*lidMakeup(mapped,uLids[2*i+j],j==0?-1.:1.,e.z);
                    }
                }else if(uEyeStyle==CLASSIC){
                    float lidShade=soft((d+vec2(0.,.206))/vec2(.82,.27));
                    // Warm lash line and a softer lower lid. Follow eye closure.
                    float rim=soft(vec2(d.x/.64,(abs(d.y)-.16*e.w)/.17));
                    lidShade+=rim*e.w*mix(1.10,.63,smoothstep(-.08,.08,d.y));
                    shadow=max(shadow,lidShade*trust);
                }
            }
            if(enabled(8)){
                vec2 z=((p-(j==0?iris.xy:iris.zw))*rot+local)/e.z;
                glint=max(glint,trust*soft(z/vec2(.19,.155))*smoothstep(.46,.95,e.w));
            }
            eye=max(eye,soft(d/vec2(.75,.37))*e.w);
            under=max(under,soft((d-vec2(0.,.32))/vec2(.73,.270)));
        }
        if(enabled(64)){
            // No per-pixel matte in the inverse map. The four broad lobes
            // follow head roll. Occluding one cheek leaves the other intact.
            vec4 loss=uOcclusion[i];
            float side=max(loss.x*smoothstep(.01,.32,-q.x),loss.y*smoothstep(.01,.32,q.x));
            float vertical=max(loss.z*smoothstep(.21,.84,y),loss.w*smoothstep(.04,.52,-y));
            float room=min(min(lo.x,lo.y),min(hi.x,hi.y))/b.x;
            float edge=.54*(1.-smoothstep(.0,.23,room));
            local*=1.-max(edge,max(side,vertical));
        }
        delta=rot*local*smoothstep(-.82,-.75,y);
    }
    if(zone<=0.)return src;
    // Suppress movements towards a black strip while keeping its edge straight.
    vec2 border=mix(lo,hi,step(vec2(0.),delta));
    // A saturating displacement has bounded slope at the crop edge.
    delta*=border*inversesqrt(vec2(.25)+border*border+3.8*delta*delta);
    uv=clamp((p+delta)*uOutTexel,uContent.xy+.5*uOutTexel,uContent.zw-.5*uOutTexel);
    src=texture(uSrc,uv).rgb;
    vec3 mask=texture(uMask,uv).rgb;
    vec4 broad=texture(uSupport,uv);
    float confidence=0.;
    // A confident centre plus consistent neighbours. A steep AI threshold
    // alone would imprint its contour on a uniformly lit cheek.
    float interior=smoothstep(.45,.96,owner==0?broad.b:broad.a);
    if(uRole.x>0.){
        // Occlusion gates colour at the sampled source pixel. Never switch
        // back to an unwarped pixel along the boundary of a moving matte.
        visible*=smoothstep(.01,.84,mask.g);
        if(uRole.y>0.){
            vec2 a=uPose[0].zw;
            vec2 at=(uv*uSrcSize-uPose[0].xy)*mat2(a,vec2(-a.y,a.x))/uRole.x+vec2(.5,.40625);
            float skinConfidence=texture(uRoleSkin,at).r;
            visible*=mix(1.,min(interior,smoothstep(.05,.58,skinConfidence)),uRole.y);
        }
        if(visible<=0.)return src;
    }
    if(enabled(256) && uRole.x==0.){
        // Choose the same track as the inverse warp. Skin confidence gates
        // colour only; changing a mask must never change the sampling map.
        vec2 crop=owner==0?uSkin.xy:uSkin.zw;
        if(crop.y>0. && crop.x>1.){
            vec4 frame=uPose[4*owner];
            vec2 axis=frame.zw;
            vec2 at=(uv*uSrcSize-frame.xy)*mat2(axis,vec2(-axis.y,axis.x))/crop.x+vec2(.5,.40625);
            float prob=owner==0?texture(uRoleSkin,at).r:texture(uExtraSkin,at).r;
            vec2 rim=min(at,1.-at);
            float valid=smoothstep(0.,.065,min(rim.x,rim.y));
            confidence=smoothstep(.62,.95,prob)*valid*crop.y;
            visible*=mix(1.,min(interior,smoothstep(.045,.57,prob)),valid*crop.y);
        }
    }
    vec4 mean=texture(uMean,uv);
    vec4 fine=texture(uFine,uv);
    vec4 ab=texture(uAB,uv);
    vec3 base=ab.a*src+ab.rgb;
    float lum=luma(src), avg=luma(mean.rgb);
    float skin=skinProb(mean.rgb);
    // Never brighten the fringe just because the polygon reaches it.
    // Gate both smoothing and tone, including when AI masks are unavailable.
    float browSkin=smoothstep(.10,.57,min(skin,skinProb(src)));
    visible*=mix(1.,browSkin,forehead);
    if(profileSkin)visible*=browSkin*smoothstep(.02,.65,mask.r);
    // An eyeglass rim or a pupil spans as few samples as a blemish
    // in a distant face. Retain measured contrast in the source pixel,
    // including frames where the low-resolution eye cut-out misses it.
    float pixels=size*float(textureSize(uMask,0).x)/uSrcSize.x;
    float distant=1.-smoothstep(16.,48.,pixels);
    float detailEdge=smoothstep(.035,.135,abs(lum-avg));
    visible*=mix(1.,.82-.74*detailEdge,distant);
    float tissue=mask.r*mix(.25,1.,skin)*smoothstep(.12,.30,lum);
    // A turned face can put the mesh perimeter across the nose. Soften
    // the broad lift across that perimeter only on confirmed facial skin.
    // No expansion outside the mesh without a confident AI observation.
    float inside=smoothstep(.38,.96,broad.g/max(zone,.25));
    float field=mix(mask.g*inside,broad.g,confidence);
    float tone=field*skin*smoothstep(.15,.40,lum);
    float inner=tissue*inside;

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
    // Boost isolated blemishes more than flat skin at low smoothing levels.
    amount+=nativeCurve*uSmooth*(1.-uSmooth)*tissue*(.64+1.60*spot)*(1.-smoothstep(.86,.97,lum));
    amount=min(1.,amount)*(1.-.58*distant);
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
    vec3 east=texture(uSrc,uv+tx).rgb, west=texture(uSrc,uv-tx).rgb;
    vec3 south=texture(uSrc,uv+ty).rgb, north=texture(uSrc,uv-ty).rgb;
    vec3 near4=(east+west+south+north)*.25;
    // The opposite sides of a compact spot are similar. A coherent
    // edge across the pixel is more likely a crease, eyelash or hair.
    float slope=max(abs(luma(east-west)),abs(luma(north-south)));
    float gradientEdge=smoothstep(.065,.18,slope)*(1.-smoothstep(.022,.087,abs(lum-luma(near4))));
    float delicate=max(max(eye,nose),max(under*.8,mask.b));
    if(enabled(1)){
        // Reconstruct three bands. The 4-neighbour residual contains fine
        // pores; the wider, skin-weighted ring isolates marks and redness.
        vec3 middle=near4-closeMean;
        float fluctuation=abs(luma(middle));
        float hair=smoothstep(.068,.166,max(abs(diff),fluctuation))
                    *(1.-skinProb(src)*.82);
        float defect=max(spot,smoothstep(.019,.085,fluctuation)*support*.64);
        float broad=mix(.055,.27,evenness)*support;
        vec3 low=mix(closeMean,mean.rgb,broad);
        float retain=mix(.28,.055,defect);
        vec3 band=low+middle*retain;
        float micro=clamp(lum-luma(near4),-.038,.038);
        // Keep measured pore contrast on clean cheeks, not the broad
        // chroma residual from a blemish. No synthetic noise or extra taps.
        float pores=cheek*evenness*(1.-delicate)*(1.-defect);
        band+=micro*(mix(.72,.14,defect)+.24*pores);
        band+=middle*.12*pores;
        float blend=amount*(1.-max(protect,hair))*(1.-nose*.75);
        float trust=support*skin*(1.-smoothstep(.003,.014,varLocal));
        if(enabled(64)){
            float flatness=1.-smoothstep(.00008,.0012,varLocal+diff*diff);
            blend*=1.-.42*flatness;
        }
        vec3 filtered=mix(src,band,blend);
        col=mix(col,filtered,trust);
        float line=gradientEdge*mix(.42,.88,delicate);
        col=mix(col,src,max(hair*.74,line)*amount);
    }
    if(enabled(512)){
        // Suppress compact red/dark outliers only when the surrounding
        // ring agrees on skin. Exclude creases, nostrils, eyes and lips.
        float isolation=1.-smoothstep(.002,.011,varLocal);
        float mark=smoothstep(.014,.073,max(-diff,red*.90));
        float odds=amount*support*isolation*(1.-protect)*(1.-mask.b)*(1.-nose);
        odds*=(1.-.94*gradientEdge)*(1.-.60*under);
        float localShadow=clamp(luma(closeMean)-lum,0.,.12);
        vec3 repair=closeMean+clamp(src-near4,vec3(-.016),vec3(.016))*.28;
        col=mix(col,repair,odds*mark*.78);
        // Retain actual fine texture on even cheeks without inventing pores.
        float grain=clamp(lum-luma(near4),-.022,.022);
        col+=odds*(1.-mark)*grain*.23;
        col+=odds*(1.-mark)*localShadow*.085;
    }
    float mouthSkin=mask.b*smoothstep(.04,.16,src.r-src.g);
    col=mix(col,near4,mouthSkin*uSmooth*.46);
    col-=mouthSkin*uSmooth*(.026+clamp(diff,-.05,.16)*.35);
    float crisp=max(max(eye*zone,mask.b*.24),mask.g*(1.-mask.r)*.48);
    float high=clamp(lum-luma(near4),-.09,.09);
    col+=high*uSharpen*(1.80*crisp+.25*tissue*(1.-amount));
    float gleam=smoothstep(.19,.60,lum);
    col+=zone*eye*uSharpen*.062*mix(-.18,1.,gleam);
    col+=under*amount*vec3(.020,.026,.027);
    float mid=clamp(4.*lum*(1.-lum),0.,1.);
    col+=tone*mid*cheek*uRuddy*vec3(.100,-.024,.038);
    float safeSkin=inner*(1.-protect)*(1.-nose)*(1.-mask.b);
    float headroom=1.-smoothstep(.71,.96,lum);
    if(enabled(4)){
        float redness=clamp(mean.r-mean.g-.105,0.,.15);
        col+=safeSkin*uSmooth*redness*vec3(-.17,.105,.060);
    }
    if(enabled(2)){
        float lift=mix(1.22,.72,smoothstep(.26,.78,avg));
        col+=safeSkin*relief*mid*mix(1.,headroom,step(0.,relief))
            *uSmooth*lift;
    }
    if(enabled(8)){
        float clarity=max(uSharpen,.54*uSmooth);
        col+=zone*clarity*mid*(eye*.48*high+glint*clamp(lum-.12,0.,.53)*.17);
    }
    float lip=mask.b*uLip*smoothstep(.10,.28,lum)*(1.-smoothstep(.65,.83,lum))
              *smoothstep(.025,.12,src.r-src.g);
    col+=lip*vec3(.056,-.060,-.048);
    if(uExtended){
        float diffShade=clamp(avg-lum,0.,.095);
        float protectSkin=tissue*(1.-protect)*(1.-nose);
        float fill=clamp(fold*head.z+under*eyesNose.y,0.,1.)*protectSkin;
        col+=fill*(.084*mid+diffShade*.68)*vec3(.94,1.,1.08);
        if(enabled(512)){
            float shadowFill=clamp(luma(closeMean)-lum,0.,.07);
            float crease=max(fold*head.z,under*eyesNose.y);
            col+=protectSkin*crease*shadowFill*headroom*.41;
        }
        if(enabled(8)){
            // Add fill only on the darker side of a crease.
            col+=fill*min(.036,diffShade*.57)*headroom;
            col+=mask.b*high*.41*max(uLip,tint.z)*(1.-teeth);
        }
        col+=tone*mid*(ridge*.081*eyesNose.w+makeup.y*contour);
        col+=tone*blushZone*mid*tint.w*blushColor();
        if(followsLids){
            col+=eyePaint*makeup.x*mid;
        }else{
            vec3 shade=vec3(.091,.160,.153);
            col-=zone*shadow*(1.-eye)*makeup.x*mid*shade;
        }
        // Keep the source lip luminance variation. Exclude
        // the oral cavity and keep bright neutral teeth out of the pigment.
        float pigment=mask.b*(1.-teeth)*smoothstep(.027,.120,src.r-src.g)
                      *smoothstep(.09,.32,lum)*(1.-smoothstep(.72,.91,lum));
        if(uLipStyle!=0)col=mix(col,lipColor(lum),pigment*tint.z*.84);
        float enamel=teeth*mask.b*smoothstep(.38,.72,lum)
                      *(1.-smoothstep(.08,.22,abs(src.r-src.g)));
        col=mix(col,vec3(lum+.138*(1.-lum)),enamel*tint.y*.85);
    }
    if(enabled(64)){
        vec3 positive=max(col-src,vec3(0.));
        col-=positive*smoothstep(vec3(.73),vec3(.98),src)*.82;
    }
    return mix(src,clamp(col,0.,1.),visible);
}

void main(){
    vec2 uv=vUv;
    vec3 src=texture(uSrc,uv).rgb;
    o=vec4(src,1.);
    vec2 lo=(uv-uContent.xy)*uSrcSize;
    vec2 hi=(uContent.zw-uv)*uSrcSize;
    if(min(min(lo.x,lo.y),min(hi.x,hi.y))<0.)return;
    // A verified image patch authorizes colour only. It never supplies
    // coordinates for shape, makeup, occlusion or skin texture.
    if(uFaceCount==0 && !uVerifiedPatch)return;

    vec3 result=src;
    if(!uWhiteningOnly && !uVerifiedPatch)result=localBeauty(lo,hi,uv,src);
    if(uWhiten>0.)result+=whitening(src,uv)*otherFaceGuard(uv);
    o=vec4(clamp(result,0.,1.),1.);
}
