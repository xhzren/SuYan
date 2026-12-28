package cn.lumina.player

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.opengl.EGL14.*
import android.opengl.GLES30.*
import android.os.Debug
import java.nio.ByteBuffer
import kotlin.math.*

internal class TrialFrame(val w:Int,val h:Int,val pixels:ByteBuffer,val face:PhotoFace,
                          val vector:FloatArray,val video:Boolean){
    val guide=Guide.video(pixels,w,h)
    val probe=PlanProbe(pixels,w,h,face,video)
    lateinit var sample:Sample
    lateinit var matte:SkinMatte
}

private fun checkRunning(){
    if(Thread.currentThread().isInterrupted)throw InterruptedException()
}

// Use a worker-owned EGL context. Never read the window, block the player's
// GL thread, or change the role catalog during a search.
private fun <T> offscreen(block:()->T):T{
    val display=eglGetDisplay(EGL_DEFAULT_DISPLAY)
    val version=IntArray(2)
    check(display!=EGL_NO_DISPLAY && eglInitialize(display,version,0,version,1))
    var surface=EGL_NO_SURFACE
    var context=EGL_NO_CONTEXT
    try{
        val config=arrayOfNulls<android.opengl.EGLConfig>(1)
        val attrs=intArrayOf(EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,0x40,
            EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_NONE)
        check(eglChooseConfig(display,attrs,0,config,0,1,IntArray(1),0) && config[0]!=null)
        context=eglCreateContext(display,config[0],EGL_NO_CONTEXT,intArrayOf(EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE),0)
        check(context!=EGL_NO_CONTEXT)
        surface=eglCreatePbufferSurface(display,config[0],intArrayOf(EGL_WIDTH,1,EGL_HEIGHT,1,EGL_NONE),0)
        check(surface!=EGL_NO_SURFACE && eglMakeCurrent(display,surface,surface,context))
        return block()
    }finally{
        eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT)
        if(surface!=EGL_NO_SURFACE)eglDestroySurface(display,surface)
        if(context!=EGL_NO_CONTEXT)eglDestroyContext(display,context)
        eglTerminate(display)
        eglReleaseThread()
    }
}

private class TrialRenderer(ctx:Context,flags:Int){
    private val mesh=FaceMesh().apply{enhancements=flags}
    private val effect=BeautyPass(ctx.assets,Quad(),Pass(ctx.assets,"COPY_FRAG"),mesh)
    private val frames=mutableListOf<Frame>()
    private lateinit var src:Frame
    private lateinit var out:Frame
    private val rgba=direct(480*480*4)
    fun render(f:TrialFrame,role:Role,plan:BeautyPlan):ByteBuffer{
        if(frames.isEmpty() || src.w!=f.w || src.h!=f.h){
            frames.forEach{it.free()};frames.clear()
            fun alloc(w:Int,h:Int,fp:Boolean)=Frame(w,h,fp).also{frames+=it}
            src=alloc(f.w,f.h,false);out=alloc(f.w,f.h,false)
            effect.resize(f.w,f.h,::alloc)
        }
        glBindTexture(GL_TEXTURE_2D,src.tex)
        glTexSubImage2D(GL_TEXTURE_2D,0,0,0,f.w,f.h,GL_RGBA,GL_UNSIGNED_BYTE,f.pixels)
        val s=f.sample
        val controls=Controls(role.personalize(plan.look,requireNotNull(s.match?.pose)))
        check(mesh.update(s,s.time,f.w,f.h,controls.effective,planned=true))
        effect.paint(out,controls,true,src,f.matte,null,s.time)
        out.bind();out.read(rgba)
        check(glGetError()==GL_NO_ERROR)
        return rgba
    }
}

internal object PlanRender{
    private fun bytes():Long{
        val rt=Runtime.getRuntime()
        return rt.totalMemory()-rt.freeMemory()+Debug.getNativeHeapAllocatedSize()
    }
    private fun read(scanner:RoleImport.Scanner,ref:ReferenceFace,video:Boolean,decode:()->Bitmap?):TrialFrame?{
        checkRunning()
        return try{
            val original=decode()?:return null
            try{
                val factor=min(1.0,480.0/max(original.width,original.height))
                val scaled=Bitmap.createScaledBitmap(original,max(1,(original.width*factor).roundToInt()),
                    max(1,(original.height*factor).roundToInt()),true)
                try{
                    val bmp=if(scaled.config==Bitmap.Config.ARGB_8888)scaled else scaled.copy(Bitmap.Config.ARGB_8888,false)
                    scanner.trial(bmp,ref,video)
                }finally{if(!scaled.isRecycled)scaled.recycle()}
            }finally{if(!original.isRecycled)original.recycle()}
        }catch(e:InterruptedException){throw e}
        catch(_:Exception){null}
    }
    private fun clip(ctx:Context,scanner:RoleImport.Scanner,ref:ReferenceFace,uri:Uri?):List<TrialFrame>{
        val origin=ref.origin?:return emptyList()
        if(uri==null)return emptyList()
        return try{
            val verified=PlanClip.open(ctx,uri,origin)?:return emptyList()
            ClipReader().use{reader->
                reader.open(ctx,verified.source)
                val frames=reader.neighbors(verified.range,origin.ptsUs).map{us->
                    val f=read(scanner,ref,true){reader.read(us)}?:return emptyList()
                    us to f
                }
                if(frames.zipWithNext().any{(a,b)->SceneBoundary.changed(a.second.guide,b.second.guide)})
                    return emptyList()
                frames.map{(us,f)->prepare(f,us/1000);f}
            }
        }catch(e:InterruptedException){throw e}
        catch(_:Exception){emptyList()}
    }
    private fun prepare(f:TrialFrame,time:Long){
        f.sample=Sample(0,time,listOf(f.face.p),contentRect(f.pixels,f.w,f.h),f.guide)
    }
    private fun project(ctx:Context,role:Role,frames:List<TrialFrame>,progress:(String)->Unit){
        val shared=Any()
        val poses=RolePoseFilter()
        for((i,f) in frames.withIndex()){
            checkRunning()
            val token=if(f.video)shared else Any()
            val t=f.sample.time
            val pose=poses.observe(token,t,ViewPose.from(f.face.p,f.w,f.h))
            val p=role.project(f.face.p,f.w,f.h,pose,f.sample.content)
            f.sample=f.sample.copy(epoch=if(f.video)100 else i,faces=listOf(p),match=RoleMatch(token,pose=pose))
        }
        progress("正在等待 AI 皮肤分割…")
        TrialSegmentation.await{
            SkinModel(ctx.assets).use{model->
                var last:SkinMatte?=null
                for((i,f) in frames.withIndex()){
                    checkRunning()
                    progress("AI 皮肤分割 · 第 ${i+1} / ${frames.size} 张")
                    val s=f.sample
                    val token=requireNotNull(s.match?.token)
                    val prior=last?.takeIf{it.token===token}
                    val bytes=model.predict(s.faces.single(),f.pixels.duplicate(),f.w,f.h,prior)
                    check(bytes.remaining()==256*256)
                    f.matte=SkinMatte(token,s.time,bytes,prior)
                    last=f.matte
                }
            }
        }
    }
    private fun fingerprint(frames:List<TrialFrame>):String{
        val hash=java.security.MessageDigest.getInstance("SHA-256")
        for(f in frames){
            val header=ByteBuffer.allocate(20).putInt(f.w).putInt(f.h).putLong(f.sample.time)
                .putInt(if(f.video)1 else 0)
            hash.update(header.array())
            hash.update(f.pixels.duplicate())
        }
        return digest(hash.digest())
    }
    fun optimize(ctx:Context,role:Role,current:BeautyPlan,source:(String)->Uri?,progress:(String)->Unit):PlanResult{
        val start=System.nanoTime()
        val flags=ctx.enhancements()
        val subject=role.copy(plans=RolePlans())
        val base=current.searchBase()
        val order=role.trialOrder()
        val photos=mutableListOf<TrialFrame>()
        return RoleImport.openScanner(ctx).use{scanner->
            for(photo in order){
                val info=photo.info?:continue
                progress("核对身份照 · 已选 ${photos.size} 张")
                val f=read(scanner,photo,false){RoleStore.readPreview(info)}?:continue
                prepare(f,0);photos+=f
                if(photos.size==3)break
            }
            if(photos.isEmpty())throw PhotoProblem("缺少匹配的清晰参考图，请补充身份照")
            progress("核对固定角度的短片与参考样本…")
            // At most one fixed center per source. A role can have pictures
            // from several videos, of which only one may still be accessible.
            var video=emptyList<TrialFrame>()
            for(ref in order.distinctBy{it.origin?.source}){
                val uri=ref.origin?.source?.let(source)?:continue
                checkRunning()
                video=clip(ctx,scanner,ref,uri)
                if(video.isNotEmpty())break
            }
            val frames=photos+video
            val key=TrialKey(digest(RoleCodec.encode(Catalog(listOf(subject)))),flags,current,fingerprint(frames))
            checkRunning()
            TrialCache.find(key)?.let{return it}
            project(ctx,subject,frames,progress)
            checkRunning()
            val peak=bytes()
            val report=offscreen{
                val renderer=TrialRenderer(ctx,flags)
                fun measure(plan:BeautyPlan)=TrialScore(frames.map{f->
                    checkRunning()
                    val rendered=renderer.render(f,subject,plan)
                    val v=scanner.model.vector(f.face.p,rendered,f.w,f.h)
                    f.probe.measure(rendered,v?.let{cosine(f.vector,it).toDouble()}?:0.0,base)
                })
                val result=PlanOptimizer.search(base,::bytes){plan,n->
                    progress("正在试调 · ${photos.size} 张照片 · ${video.size} 帧短片\n第 $n 组，最多 ${PlanOptimizer.LIMIT} 组")
                    measure(plan)
                }
                result.comparedTo(current){
                    progress("正在核对当前方案…")
                    measure(current)
                }
            }
            report.copy(ms=(System.nanoTime()-start)/1_000_000,peakBytes=max(report.peakBytes,peak))
                .also{TrialCache.store(key,it)}
        }
    }
}
