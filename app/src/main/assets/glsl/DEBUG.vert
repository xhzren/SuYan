#version 300 es
in vec2 aPos;
in vec3 aVal;
uniform vec4 uWindow;
uniform int uMode;
uniform float uSize;
out vec2 vUv;
out vec3 vTint;

void main(){
    vTint=aVal;
    gl_PointSize=uSize;
    if(uMode==1 || uMode==2){
        vec2 pos=(aPos-uWindow.xy)/uWindow.zw;
        gl_Position=vec4(pos.x*2.-1.,1.-pos.y*2.,0.,1.);
        vUv=aPos;
    }else{
        gl_Position=vec4(aPos,0.,1.);
        vUv=vec2(.5+.5*aPos.x,.5-.5*aPos.y);
    }
}
