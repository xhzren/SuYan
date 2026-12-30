#version 300 es
precision highp float;
out vec4 o;

// A 33³ RGB cube, laid out as 33 adjacent blue slices. Bake the lift
// rather than the final RGB so that zero intensity preserves every code.
// RGBA8 holds 0..0.2 per channel with sub-code precision.
void main(){
    vec2 at=floor(gl_FragCoord.xy);
    vec3 c=vec3(mod(at.x,33.),at.y,floor(at.x/33.))/32.;
    float y=dot(c,vec3(.299,.587,.114));
    // Keep the calibrated response in the shadows. In lighter skin,
    // preserve colour variation while lifting blue further than green.
    vec3 t=clamp(c-.45,-.4,.18);
    vec3 gain=vec3(.098,.113,.118)+t*(vec3(-.068,0.,-.136)+t*vec3(.014,.243,-.587));
    vec3 middle=4.*c*(1.-c)*gain*(1.-smoothstep(vec3(.72),vec3(.98),c));
    float bright=smoothstep(.52,.735,y);
    float chroma=smoothstep(.025,.18,c.r-c.b);
    vec3 light=vec3(.172*(1.-c.r),.056,.070);
    // A gentle midtone shoulder restores chroma response before the highlight rolloff.
    float shoulder=smoothstep(.49,.65,y)*(1.-smoothstep(.67,.80,y));
    light*=1.+vec3(.12,.19,.26)*shoulder;
    light.gb*=1.-smoothstep(vec2(.735,.70),vec2(.98,.96),c.gb);
    light*=mix(.55,1.,chroma);
    o=vec4(5.*mix(middle,light,bright),1.);
}
