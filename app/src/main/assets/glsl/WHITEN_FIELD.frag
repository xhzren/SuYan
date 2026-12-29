#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 o;
uniform sampler2D uSrc;
uniform vec2 uStep;

// A coarse colour neighbourhood, independent of landmarks and face count.
// Sample the downscaled source before any makeup or spatial deformation.
float support(vec3 c){
    float y=dot(c,vec3(.299,.587,.114));
    return smoothstep(.012,.13,c.r-c.b)*smoothstep(0.,.047,c.r-c.g)
          *smoothstep(-.086,0.,c.g-c.b)*smoothstep(.03,.18,y);
}
void main(){
    float sum=0.;
    for(int y=-1;y<=1;y++)
        for(int x=-1;x<=1;x++)
            sum+=support(texture(uSrc,vUv+vec2(float(x),float(y))*uStep).rgb);
    o=vec4(sum/9.,0.,0.,1.);
}
