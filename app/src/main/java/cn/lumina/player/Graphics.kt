package cn.lumina.player

import android.content.res.AssetManager
import android.opengl.GLES30.*
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import java.nio.*

private fun obj(gen:(Int,IntArray,Int)->Unit)=IntArray(1).also{gen(1,it,0)}[0]
fun texture(target:Int=GL_TEXTURE_2D):Int {
    val id=obj(::glGenTextures)
    glBindTexture(target,id)
    glTexParameteri(target,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
    glTexParameteri(target,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
    glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
    glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
    return id
}
class Frame(val w:Int,val h:Int,high:Boolean=false,format:Int=GL_RGBA){
    val tex=texture()
    val fbo=obj(::glGenFramebuffers)
    init{
        fun allocate(fp:Boolean){
            val storage=when(format){GL_RED->GL_R8;GL_RG->GL_RG8;else->if(fp)GL_RGBA16F else GL_RGBA8}
            glTexImage2D(GL_TEXTURE_2D,0,storage,w,h,0,format,if(fp)GL_HALF_FLOAT else GL_UNSIGNED_BYTE,null)
            glBindFramebuffer(GL_FRAMEBUFFER,fbo)
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0)
        }
        allocate(high)
        if(high && glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)allocate(false)
        if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE){
            free()
            error("Framebuffer $w x $h")
        }
    }
    fun bind(){glBindFramebuffer(GL_FRAMEBUFFER,fbo);glViewport(0,0,w,h)}
    fun read(data:ByteBuffer){
        data.clear()
        glReadPixels(0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,data)
        data.rewind()
    }
    fun free(){glDeleteTextures(1,intArrayOf(tex),0);glDeleteFramebuffers(1,intArrayOf(fbo),0)}
}
class Pass(assets:AssetManager,name:String){
    private val program=glCreateProgram()
    private val uniforms=HashMap<String,Int>()
    init{
        fun attach(type:Int,file:String){
            val shader=glCreateShader(type)
            glShaderSource(shader,assets.open("glsl/"+file).bufferedReader().use{it.readText()})
            glCompileShader(shader)
            val status=IntArray(1)
            glGetShaderiv(shader,GL_COMPILE_STATUS,status,0)
            check(status[0]==1){file+" "+glGetShaderInfoLog(shader)}
            glAttachShader(program,shader)
            glDeleteShader(shader)
        }
        attach(GL_VERTEX_SHADER,when(name){
            "MASK_FRAG"->"MASK_VERT.vert"
            "DEBUG"->"DEBUG.vert"
            else->"FULLSCREEN_VERT.vert"
        })
        attach(GL_FRAGMENT_SHADER,name+".frag")
        glBindAttribLocation(program,0,"aPos")
        if(name=="MASK_FRAG" || name=="DEBUG")glBindAttribLocation(program,1,"aVal")
        glLinkProgram(program)
        val ok=IntArray(1)
        glGetProgramiv(program,GL_LINK_STATUS,ok,0)
        check(ok[0]==1){name+" "+glGetProgramInfoLog(program)}
    }
    operator fun get(key:String)=uniforms.getOrPut(key){glGetUniformLocation(program,key)}
    fun free(){glDeleteProgram(program)}
    fun begin(dest:Frame?=null){dest?.bind();glUseProgram(program)}
    fun sampler(key:String,slot:Int,id:Int,external:Boolean=false){
        glActiveTexture(GL_TEXTURE0+slot)
        glBindTexture(if(external)GL_TEXTURE_EXTERNAL_OES else GL_TEXTURE_2D,id)
        glUniform1i(get(key),slot)
    }
    fun f(key:String,value:Float)=glUniform1f(get(key),value)
    fun v(key:String,x:Float,y:Float)=glUniform2f(get(key),x,y)
    fun i(key:String,value:Int)=glUniform1i(get(key),value)
}
class Quad {
    private val buffer=obj(::glGenBuffers)
    private val mesh=obj(::glGenBuffers)
    init {
        val points=direct(24).asFloatBuffer().apply{put(floatArrayOf(-1f,-1f,3f,-1f,-1f,3f));flip()}
        glBindBuffer(GL_ARRAY_BUFFER,buffer)
        glBufferData(GL_ARRAY_BUFFER,24,points,GL_STATIC_DRAW)
        glEnableVertexAttribArray(0)
    }
    fun draw(){
        glBindBuffer(GL_ARRAY_BUFFER,buffer)
        glVertexAttribPointer(0,2,GL_FLOAT,false,8,0)
        glDrawArrays(GL_TRIANGLES,0,3)
    }
    fun mask(face:FaceMesh){
        fun drawPart(data:FloatBuffer,blend:Int){
            glBlendEquation(blend)
            glBufferData(GL_ARRAY_BUFFER,data.remaining()*4,data,GL_STREAM_DRAW)
            glDrawArrays(GL_TRIANGLES,0,data.remaining()/5)
        }
        glClear(GL_COLOR_BUFFER_BIT)
        glBindBuffer(GL_ARRAY_BUFFER,mesh)
        glVertexAttribPointer(0,2,GL_FLOAT,false,20,0)
        glEnableVertexAttribArray(1)
        glVertexAttribPointer(1,3,GL_FLOAT,false,20,8)
        glEnable(GL_BLEND);glBlendFunc(GL_ONE,GL_ONE)
        drawPart(face.fill,GL_MAX)
        drawPart(face.cut,GL_MIN)
        drawPart(face.lips,GL_MAX)
        glDisable(GL_BLEND);glBlendEquation(GL_FUNC_ADD);glDisableVertexAttribArray(1)
    }
}

// One presentation pass per pane. Sampling a second viewport reuses the
// same decoded frame, landmarks and beauty output. No second video clock.
internal fun Pass.present(quad:Quad,size:VideoSizePx,window:VideoWindow,mode:Comparison,
                          original:Int,processed:Int,mask:Int,density:Float,
                          upscale:Float=0f,fill:Boolean=false,export:Boolean=false,inset:Int=0,
                          preview:Boolean=false):Crop {
    glBindFramebuffer(GL_FRAMEBUFFER,0)
    glClear(GL_COLOR_BUFFER_BIT)
    begin()
    sampler("uOriginal",1,original)
    sampler("uFaceMask",2,mask)
    i("uHideGrip",if(export)1 else 0)
    fun draw(area:Crop,tex:Int,weight:Float){
        glViewport(area.left,size.h+inset-area.top-area.height,area.width,area.height)
        sampler("uFrame",0,tex)
        f("uUpscale",weight)
        val offset=if(preview)area.previewOffset(size.movieW) else 0f
        v("uPreviewStep",offset/size.movieW,offset/size.movieH)
        glUniform4f(get("uWindow"),area.u,area.v,area.du,area.dv)
        glUniform4f(get("uDivider"),if(mode==Comparison.AXIS)area.split else -1f,
            area.width.toFloat(),area.height.toFloat(),density)
        quad.draw()
    }
    val output=size.crop(window,second=true,fill=fill,export=export)
    if(mode==Comparison.DUAL)draw(size.crop(window,fill=fill,export=export),original,0f)
    val scale=output.width/(size.movieW*output.du)
    draw(output,processed,((scale-1f)*1.6f).coerceIn(0f,1f)*upscale)
    return output
}
