package cn.lumina.player

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14.*
import android.opengl.EGLExt
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES30.*
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.*

// Worker-owned recordable EGL surface. The playback SurfaceView, decoder
// texture and detector buffers are never borrowed by an export.
internal fun withEncoderSurface(output:Surface,block:(submit:(Long)->Unit)->Unit){
    val display=eglGetDisplay(EGL_DEFAULT_DISPLAY)
    val version=IntArray(2)
    check(display!=EGL_NO_DISPLAY && eglInitialize(display,version,0,version,1))
    var surface=EGL_NO_SURFACE
    var context=EGL_NO_CONTEXT
    try{
        val config=arrayOfNulls<android.opengl.EGLConfig>(1)
        val attrs=intArrayOf(EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,0x40,
            EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,0x3142 /* EGL_RECORDABLE_ANDROID */,1,EGL_NONE)
        check(eglChooseConfig(display,attrs,0,config,0,1,IntArray(1),0) && config[0]!=null)
        context=eglCreateContext(display,config[0],EGL_NO_CONTEXT,intArrayOf(EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE),0)
        check(context!=EGL_NO_CONTEXT)
        surface=eglCreateWindowSurface(display,config[0],output,intArrayOf(EGL_NONE),0)
        check(surface!=EGL_NO_SURFACE && eglMakeCurrent(display,surface,surface,context))
        block { ptsUs->
            check(EGLExt.eglPresentationTimeANDROID(display,surface,ptsUs*1000L))
            check(eglSwapBuffers(display,surface))
        }
    }finally{
        eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT)
        if(surface!=EGL_NO_SURFACE)eglDestroySurface(display,surface)
        if(context!=EGL_NO_CONTEXT)eglDestroyContext(display,context)
        eglTerminate(display)
        eglReleaseThread()
    }
}

internal class ExportRender(ctx:Context,private val plan:ExportPlan,private val size:VideoSizePx,
                            private val rotation:Int,private val exact:Boolean=false):AutoCloseable {
    private val w=size.movieW
    private val h=size.movieH
    private val scale=min(1f,480f/max(w,h))
    private val small=Frame(max(4,(w*scale).roundToInt()),max(4,(h*scale).roundToInt()))
    private val rgba=direct(small.w*small.h*4)
    private val raw=Frame(w,h)
    private val processed=Frame(w,h)
    private val quad=Quad()
    private val decode=Pass(ctx.assets,"DECODE")
    private val present=Pass(ctx.assets,"PRESENT")
    private val copy=Pass(ctx.assets,"COPY_FRAG")
    private val face=FaceMesh().apply{enhancements=plan.flags}
    private val effect=BeautyPass(ctx.assets,quad,copy,face).apply{
        resize(small.w,small.h,::Frame)
    }
    private val analyzer=FaceAnalyzer(ctx,{throw ExportProblem(it)},{},offline=true,exact=exact)
    private var previous:Guide?=null
    private var shot=0
    private val transform=FloatArray(16)
    private val oes=texture(GL_TEXTURE_EXTERNAL_OES)
    private val stream=SurfaceTexture(oes)
    val input=Surface(stream)
    private val ready=Semaphore(0)
    private val callbacks=HandlerThread("ExportFrames")

    fun open(){
        analyzer.open()
        glClearColor(0f,0f,0f,1f)
        callbacks.start()
        stream.setOnFrameAvailableListener({ready.release()},Handler(callbacks.looper))
    }

    // Exactly one decoder buffer is released for rendering at a time.
    // Await that texture before asking for another frame, even on slow devices.
    fun render(ptsUs:Long){
        if(!ready.tryAcquire(10,TimeUnit.SECONDS))throw ExportProblem("等待解码画面超时")
        stream.updateTexImage()
        stream.getTransformMatrix(transform)
        if(rotation!=0){
            Matrix.translateM(transform,0,.5f,.5f,0f)
            Matrix.rotateM(transform,0,rotation.toFloat(),0f,0f,1f)
            Matrix.translateM(transform,0,-.5f,-.5f,0f)
        }
        decode.begin(raw);decode.sampler("uVideo",0,oes,true)
        glUniform4f(decode["uSource"],0f,0f,1f,1f)
        decode.v("uFootprint",0f,0f)
        glUniformMatrix4fv(decode["uTransform"],1,false,transform,0)
        quad.draw()
        copy.begin(small);copy.sampler("uSrc",0,raw.tex);quad.draw()
        small.read(rgba)
        val guide=Guide.video(rgba,small.w,small.h)
        if(SceneBoundary.changed(previous,guide))shot++
        previous=guide
        val time=ptsUs/1000L
        val data=analyzer.sample(rgba,small.w,small.h,shot,time,guide,plan.book,false,
            Enhancement.SKIN.enabled(plan.flags))
        val role=plan.book.current
        val pose=data.match?.pose
        val c=if(role!=null && pose!=null)
            plan.controls.copy(look=role.personalize(plan.controls.look,pose)) else plan.controls
        val valid=face.update(data,time,w,h,c.effective,guide,role?.plans?.active!=null)
        val skin=analyzer.roles.matteFor(data.match?.token,time)?:face.visibleTracks[0]?.slot?.at(time)
        val extra=face.visibleTracks[1]?.slot?.at(time)
        // A tracked-only face can still point at an old slot. Never use its
        // matte in a buffered frame, even if the live fade would accept it.
        effect.paint(processed,c,valid,raw,skin.forRender(time,exact),extra.forRender(time,exact),time)
        present.present(quad,size,plan.window,c.mode,raw.tex,processed.tex,effect.matte.tex,
            max(1f,min(size.w,size.h)/540f),export=true)
        check(glGetError()==GL_NO_ERROR)
    }

    override fun close(){
        stream.setOnFrameAvailableListener(null)
        callbacks.quitSafely()
        input.release()
        stream.release()
        analyzer.close()
    }
}
