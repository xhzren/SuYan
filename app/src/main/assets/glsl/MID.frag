#version 300 es
precision highp float;
in vec2 vUv;
out vec4 color;
uniform sampler2D uA,uB,uFlow,uMix;
uniform vec4 uWindow;
void main(){
   vec2 uv=uWindow.xy+vec2(vUv.x,1.0-vUv.y)*uWindow.zw;
   vec4 shift=(texture(uFlow,uv)*255.0-128.0)/(20.0*24.0);
   vec3 a=texture(uA,uv+shift.xy).rgb;
   vec3 b=texture(uB,uv+shift.zw).rgb;
   vec3 still=texture(uB,uv).rgb;
   float moving=smoothstep(0.012,0.075,length(texture(uA,uv).rgb-still));
   vec3 mid=mix(b,a,texture(uMix,uv).r);
   color=vec4(mix(still,mid,moving),1.0);
}
