#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 o;
uniform sampler2D uSrc;
uniform vec2 uRadius;
// Ring statistics at blemish scale. Reject nearly white subtitles and deep
// shadows. Alpha is support, so a non-skin patch cannot vote for inpainting.
void main(){
    vec4 sum=vec4(0.);
    vec2 d=uRadius;
    const vec2 dir[12]=vec2[](
        vec2(1.,0.),vec2(.866,.5),vec2(.5,.866),vec2(0.,1.),
        vec2(-.5,.866),vec2(-.866,.5),vec2(-1.,0.),vec2(-.866,-.5),
        vec2(-.5,-.866),vec2(0.,-1.),vec2(.5,-.866),vec2(.866,-.5));
    for(int i=0;i<12;i++){
        vec3 c=texture(uSrc,vUv+d*dir[i]).rgb;
        float w=smoothstep(.008,.08,c.r-c.b)*smoothstep(.10,.32,c.g)
                 *(1.-smoothstep(.84,.97,c.b));
        sum+=vec4(c,1.)*w;
    }
    o=vec4(sum.rgb/max(.001,sum.a),sum.a/12.);
}
