package cn.lumina.player

import android.content.Context
import android.opengl.GLSurfaceView
import android.opengl.GLES30.*
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.graphics.SurfaceTexture
import android.graphics.Bitmap
import android.os.*
import android.view.Surface
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.*

// Editor-only snapshot. Its catalog selects the edited role without
// changing the player selection. A null photo means a decoder is attached.
internal class PlanTrial(val book:Catalog,val photo:Bitmap?,val controls:Controls,val left:Look?)

class Film(context:Context, private val attach:(Surface)->Unit, private val notice:(String)->Unit,
           private val failed:()->Unit, private val inPlace:Boolean=false,
           private val priority:Boolean=false):GLSurfaceView(context), GLSurfaceView.Renderer {
    @Volatile private var closed=false
    @Volatile private var broken=false
    @Volatile var running=false
    @Volatile var speed=1f
    @Volatile var strength=Controls(Look())
    @Volatile internal var trial:PlanTrial?=null
        set(value){field=value;requestRender()}
    private var lastPhoto:Bitmap?=null
    private var shownLeft:Look?=null
    @Volatile var sourceSize=Pair(0,0)
    @Volatile var count=-1
    @Volatile var boosting=false
    @Volatile private var epoch=0
    private val pending=AtomicBoolean()
    private val transform=FloatArray(16)
    private val face=FaceMesh(requireFace=inPlace)
    private lateinit var finder:Portrait
    private var oes=0
    @Volatile private var st:SurfaceTexture?=null
    @Volatile private var capture:CaptureInput?=null
    @Volatile private var legacy:LegacyCapture?=null
    internal var onLayerReady:((Int)->Unit)?=null
    internal val layerEpoch get()=epoch
    @Volatile internal var layerSuspended=true
    internal val sampleRate=SampleRate()
    private var notifiedEpoch=-1
    private var askedPriority=false
    private val drainCapture=Runnable{if(!closed && !layerSuspended)requestRender()}
    private var nextCaptureFrame=0L
    private var scheduled=false
    private val drawCapture=Runnable{
        scheduled=false
        if(!closed && !broken){
            nextCaptureFrame=SystemClock.uptimeMillis()+FrameTimeline.SAMPLE_MS
            pending.set(true)
            requestRender()
        }
    }

    // Called while the virtual display is detached. Both the buffer and the
    // GL crop must describe the same projection before the producer starts.
    internal fun prepareCapture(input:CaptureInput,surface:Surface):Surface{
        legacy?.close()
        cancelCaptureCallbacks()
        st?.setDefaultBufferSize(input.bufferW,input.bufferH)
        capture=input
        legacy=if(Build.VERSION.SDK_INT<=28)LegacyCapture(input,{
            if(!closed && !pending.getAndSet(true))requestRender()
        },::fail) else null
        flush()
        return legacy?.surface ?: surface
    }
    private fun cancelCaptureCallbacks(){
        removeCallbacks(drawCapture)
        removeCallbacks(drainCapture)
        scheduled=false;pending.set(false);nextCaptureFrame=0
    }

    // After detaching a VirtualDisplay, even an already posted frame callback
    // can belong to the old size or task. Give every rebind a fresh queue.
    internal fun renewCapture(){
        cancelCaptureCallbacks()
        flush()
        queueEvent {
            if(closed || broken)return@queueEvent
            try{
                st?.setOnFrameAvailableListener(null)
                surface?.release();st?.release()
                glDeleteTextures(1,intArrayOf(oes),0)
                createInput()
            }catch(e:Throwable){fail(e)}
        }
    }

    @Volatile private var surface:Surface?=null
    private var screenW=1
    private var screenH=1
    private var w=0;private var h=0
    private val frames=FrameTimeline()
    private val shots=ShotTimeline()
    private var shownShot=-1
    private val shotStats=ShotStats()
    private var submissionMs:Float?=null
    private var guide:Guide?=null
    private var olderGuide:Guide?=null
    private lateinit var scratch:java.nio.ByteBuffer
    @Volatile internal var window=VideoWindow()
        set(value){field=value;requestRender()}
    @Volatile internal var fillScreen=false
        set(value){field=value;requestRender()}
    @Volatile internal var panelInset=0
        set(value){field=value;requestRender()}
    private val density=resources.displayMetrics.density
    private val smartPrefs=context.smartPrefs()
    @Volatile private var requestedEnhancements=context.enhancements()
    private val smartListener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,_->
        requestedEnhancements=context.enhancements()
        if(!closed)requestRender()
    }
    private val debugPrefs=context.debugPrefs()
    @Volatile private var requestedDebug=context.debugOptions()
    private val debugListener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,_->
        requestedDebug=context.debugOptions()
        if(!closed)requestRender()
    }
    private val noDiagnostics=DebugOptions()
    private var debug=noDiagnostics
    private var diagnostics:DebugRenderer?=null
    private var debugFailed=false
    private var debugRefresh=false
    private var shownFaces=0
    private var shownSkin:SkinMatte?=null
    private var shownRaw=0
    private var shownControls:Controls?=null
    private var shownData:Sample?=null
    private var outputValid=false
    private var waitUntil=-1L
    @Volatile private var waiting=false
    private var displayed=-1L
    @Volatile private var lastAnalyze=-1L
    private var lastEpoch=-1
    private var hasImage=false
    @Volatile private var serial=0L
    private var shownIdx=0
    @Volatile private var model:Motion?=null
    @Volatile private var preparingMotion=false
    @Volatile var unavailable=false
    private var slow=0

    private var pairValid=false
    private lateinit var quad:Quad
    private lateinit var decode:Pass
    private lateinit var present:Pass
    private lateinit var shrink:Pass
    private lateinit var box:Pass
    private lateinit var coeff:Pass
    private lateinit var pores:Pass
    private lateinit var mask:Pass
    private lateinit var beauty:Pass
    private lateinit var copy:Pass
    private lateinit var mid:Pass
    private lateinit var raw:Frame
    private lateinit var previous:Frame
    private lateinit var small:Frame
    private lateinit var tmp:Frame
    private lateinit var aux:Frame
    private lateinit var mean:Frame
    private lateinit var ab:Frame
    private lateinit var matte:Frame
    private lateinit var flowInput:Frame
    private lateinit var out:Array<Frame>
    private val fbos=ArrayList<Frame>()
    private var extraTexture=0
    private var uploadedExtra:SkinMatte?=null
    private var requestedSkin=false
    private var roleTexture=0
    private var uploaded:SkinMatte?=null
    private var roleBook:Catalog?=null
    private val roleChanged:()->Unit={if(!closed)requestRender()}
    private var field=0
    private var mix=0

    private fun info(msg:String){post{if(!closed)notice(msg)}}
    init{
        RoleStore.watch(context,roleChanged)
        smartPrefs.registerOnSharedPreferenceChangeListener(smartListener)
        debugPrefs.registerOnSharedPreferenceChangeListener(debugListener)
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8,8,8,8,0,0)
        preserveEGLContextOnPause=true
        setRenderer(this)
        renderMode=RENDERMODE_WHEN_DIRTY
        finder=Portrait(context,::info){if(!closed && (!running || waiting || lastAnalyze<0))requestRender()}
    }
    fun configure(c:Controls){
        if(c.motion && !strength.motion && !preparingMotion && model==null){
            preparingMotion=true
            // Creating the interpreter should not stall the decoder's surface or GL thread.
            val assets=context.applicationContext.assets
            Thread({
                try{
                    val engine=Motion(assets)
                    synchronized(this){if(closed)engine.close() else model=engine}
                }catch(e:Throwable){
                    unavailable=true
                    Log.e("Lumina","Load motion",e)
                    info("此设备暂时无法启用补帧")
                }finally{preparingMotion=false}
            },"MotionLoader").start()
        }
        strength=c
        requestRender()
    }
    fun flush(){epoch++;count=0;requestRender()}
    fun dispose(){
        closed=true
        cancelCaptureCallbacks()
        legacy?.close()
        RoleStore.unwatch(roleChanged)
        smartPrefs.unregisterOnSharedPreferenceChangeListener(smartListener)
        debugPrefs.unregisterOnSharedPreferenceChangeListener(debugListener)
        finder.close()
        queueEvent {
            st?.setOnFrameAvailableListener(null)
            diagnostics?.release();diagnostics=null
            surface?.release();st?.release();surface=null;st=null
            synchronized(this){model?.close();model=null}
        }
    }
    private fun fail(e:Throwable){
        Log.e("Lumina","GL pipeline",e)
        if(!broken){broken=true;post{if(!closed)failed()}}
    }
    override fun onSurfaceCreated(gl:GL10?,config:EGLConfig?){
        if(closed)return
        try{
            if(inPlace && priority && !askedPriority){
                askedPriority=true
                RenderPriority.request{ok->
                    info(if(ok)"渲染线程已提高优先级" else "Root 调度不可用，已使用普通调度")
                }
            }
            surface?.release();st?.release()
            diagnostics=null;debugFailed=false
            fbos.clear();w=0;h=0;hasImage=false;outputValid=false;pending.set(false)
            quad=Quad()
            fun pass(n:String)=Pass(context.assets,n)
            decode=pass("DECODE");present=pass("PRESENT");copy=pass("COPY_FRAG")
            shrink=pass("DOWN_FRAG");box=pass("BOX_FRAG");coeff=pass("AB_FRAG");pores=pass("NEIGHBOURS")
            mask=pass("MASK_FRAG");beauty=pass("FINAL_FRAG");mid=pass("MID")
            field=texture();mix=texture();roleTexture=texture();uploaded=null
            glTexImage2D(GL_TEXTURE_2D,0,GL_R8,256,256,0,GL_RED,GL_UNSIGNED_BYTE,null)
            extraTexture=texture();uploadedExtra=null
            glTexImage2D(GL_TEXTURE_2D,0,GL_R8,256,256,0,GL_RED,GL_UNSIGNED_BYTE,null)
            createInput()
            glClearColor(0f,0f,0f,1f)
            Log.i("Lumina","Video shaders ready")
        }catch(e:Throwable){fail(e)}
    }
    private fun createInput(){
        oes=texture(GL_TEXTURE_EXTERNAL_OES)
        val stream=SurfaceTexture(oes)
        st=stream
        stream.setOnFrameAvailableListener({
            if(!closed && !broken && st===stream){
                if(capture==null){pending.set(true);requestRender()}
                else if(!scheduled && !pending.get()){
                    // A repaint requested by inference must not advance
                    // the producer ahead of the next sampling interval.
                    scheduled=true
                    val now=SystemClock.uptimeMillis()
                    postDelayed(drawCapture,max(0L,nextCaptureFrame-now))
                }
            }
        },Handler(Looper.getMainLooper()))
        val sink=Surface(stream)
        surface=sink
        // Start the player with the model warm, without blocking the UI
        // or holding up an unsupported device indefinitely.
        val deadline=SystemClock.uptimeMillis()+650
        post(object:Runnable {
            override fun run(){
                if(closed || surface!==sink)return
                if(!strength.on || finder.ready || SystemClock.uptimeMillis()>=deadline)attach(sink)
                else postDelayed(this,16)
            }
        })
    }
    override fun onSurfaceChanged(gl:GL10?,width:Int,height:Int){
        screenW=width;screenH=height
    }
    private fun resize(width:Int,height:Int){
        fbos.forEach{it.free()};fbos.clear()
        w=width;h=height
        fun frame(x:Int,y:Int,fp:Boolean=false)=Frame(x,y,fp).also{fbos.add(it)}
        if(inPlace){
            val limit=IntArray(1)
            glGetIntegerv(GL_MAX_TEXTURE_SIZE,limit,0)
            check(max(w,h)<=limit[0]){"Shared application exceeds the GPU texture limit"}
        }
        raw=frame(w,h)
        previous=frame(w,h)
        // Stable sharing keeps both source frames. Only interpolation needs
        // a second full-size output, and it is never enabled for projection.
        out=Array(if(inPlace)1 else 2){frame(w,h)}
        val s=min(1f,480f/max(w,h))
        val x=max(4,(w*s).roundToInt());val y=max(4,(h*s).roundToInt())
        small=frame(x,y)
        scratch=direct(x*y*4)
        outputValid=false
        val fp=glGetString(GL_EXTENSIONS)?.contains("color_buffer_half_float")==true ||
                glGetString(GL_EXTENSIONS)?.contains("color_buffer_float")==true
        tmp=frame(x,y,fp);aux=frame(x,y,fp);mean=frame(x,y,fp);ab=frame(x,y,fp)
        matte=frame(x,y);flowInput=frame(48,48)
        lastAnalyze=-1;pairValid=false
    }
    private fun uploadSkin(skin:SkinMatte?){
        if(skin!=null && skin!==uploaded){
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,256,256,GL_RED,GL_UNSIGNED_BYTE,skin.bytes.duplicate())
        }
        uploaded=skin
    }
    private fun uploadExtra(extra:SkinMatte?){
        if(extra!=null && extra!==uploadedExtra){
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,256,256,GL_RED,GL_UNSIGNED_BYTE,extra.bytes.duplicate())
        }
        uploadedExtra=extra
    }
    private fun paint(o:Frame,c:Controls,valid:Boolean,raw:Frame,skin:SkinMatte?,extra:SkinMatte?,time:Long){
        val p=c.effective
        if(!valid || !c.on || c.amount==0){
            if(valid && debug.graphics){
                mask.begin(matte);quad.mask(face)
                glActiveTexture(GL_TEXTURE5);glBindTexture(GL_TEXTURE_2D,roleTexture)
                uploadSkin(skin)
                glActiveTexture(GL_TEXTURE6);glBindTexture(GL_TEXTURE_2D,extraTexture)
                uploadExtra(extra)
            }
            copy.begin(o);copy.sampler("uSrc",0,raw.tex);quad.draw()
            return
        }
        val dx=1f/mean.w;val dy=1f/mean.h
        val step=max(.35f,(face.faceHeight*.035f).coerceIn(4f,48f)*mean.w/w/6f)
        fun blur(src:Frame,dest:Frame,x:Float,y:Float) {
            box.begin(dest);box.sampler("uTex",0,src.tex)
            box.v("uDir",x,y);quad.draw()
        }
        shrink.begin(tmp);shrink.sampler("uSrc",0,raw.tex);shrink.v("uStep",dx/3,dy/3);quad.draw()
        blur(tmp,aux,step*dx,0f);blur(aux,mean,0f,step*dy)
        coeff.begin(tmp);coeff.sampler("uMean",0,mean.tex);coeff.f("uEps",.0014f+.0050f*p.smooth*p.smooth);quad.draw()
        blur(tmp,aux,step*dx,0f);blur(aux,ab,0f,step*dy)
        // Reuse the intermediate texture after the last guided filter pass.
        pores.begin(tmp);pores.sampler("uSrc",0,raw.tex)
        val radius=(face.faceHeight*.015f).coerceIn(2.8f,22f)
        pores.v("uRadius",radius/w,radius/h);quad.draw()
        mask.begin(matte);quad.mask(face)
        with(beauty){
            begin(o)
            sampler("uSrc",0,raw.tex);sampler("uMean",1,mean.tex)
            sampler("uAB",2,ab.tex);sampler("uMask",3,matte.tex);sampler("uFine",4,tmp.tex)
            sampler("uRoleSkin",5,roleTexture)
            uploadSkin(skin)
            v("uRole",face.roleScale,skin?.weightAt(time)?:0f)
            sampler("uExtraSkin",6,extraTexture)
            uploadExtra(extra)
            glUniform4f(get("uSkin"),face.features[7],skin?.weightAt(time)?:0f,
                face.features[15],extra?.weightAt(time)?:0f)
            glUniform4fv(get("uContent"),1,face.content,0)
            v("uSrcSize",w.toFloat(),h.toFloat());v("uOutTexel",1f/w,1f/h)
            f("uSmooth",p.smooth);f("uWhiten",p.light);f("uRuddy",p.blush);f("uLip",p.lips)
            f("uSharpen",p.detail)
            i("uEyeStyle",p.eye.code)
            i("uLipStyle",p.makeup.lip.code)
            i("uBlushStyle",p.makeup.blush.code)
            i("uContourStyle",p.makeup.contour.code)
            i("uExtended",if(p.extended)1 else 0)
            i("uEnhance",face.enhancements)
            glUniform4fv(get("uAdaptive[0]"),face.nf*2,face.adaptive,0)
            glUniform4fv(get("uAdjust[0]"),6,p.uniforms,0)
            glUniform4fv(get("uFeatures[0]"),face.nf*2,face.features,0)
            i("uFaceCount",face.nf)
            glUniform4fv(get("uEyes[0]"),face.nf*2,face.eyes,0)
            if(p.eye.followsLids)glUniform4fv(get("uLids[0]"),face.nf*2,face.lids,0)
            glUniform4fv(get("uPose[0]"),face.nf*4,face.pose,0)
            quad.draw()
        }
    }
    private fun interpolate(start:Long,input:Frame):Boolean {
        try{
            val m=model ?: return false
            copy.begin(flowInput);copy.sampler("uSrc",0,input.tex);quad.draw()
            flowInput.read(m.frame)
            if(!m.compute())return false
            if(SystemClock.uptimeMillis()-start>44)slow++ else slow=max(0,slow-1)
            if(slow>=4){unavailable=true;info("补帧耗时较长，已回到原帧率");return false}
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D,field)
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,24,24,0,GL_RGBA,GL_UNSIGNED_BYTE,m.packed)
            glBindTexture(GL_TEXTURE_2D,mix)
            glTexImage2D(GL_TEXTURE_2D,0,GL_R8,24,24,0,GL_RED,GL_UNSIGNED_BYTE,m.mask)
            return true
        }catch(e:Throwable){
            Log.e("Lumina","Interpolation",e);unavailable=true;info("此设备暂时无法启用补帧");return false
        }
    }
    private fun display(intermediate:Boolean){
        glBindFramebuffer(GL_FRAMEBUFFER,0)
        glClear(GL_COLOR_BUFFER_BIT)
        if(screenW<=0 || screenH<=0)return
        val area=window.fit(screenW,max(1,screenH-panelInset),w,h,fillScreen)
        glViewport(area.left,screenH-area.top-area.height,area.width,area.height)
        val c=trial?.controls?:strength
        // After a seek the cached beauty buffer may outlive its source texture.
        val paired=displayed>=0 && shownRaw!=0
        if(intermediate && c.interpolate){
            mid.begin();mid.sampler("uA",0,out[1-shownIdx].tex);mid.sampler("uB",1,out[shownIdx].tex)
            mid.sampler("uFlow",2,field);mid.sampler("uMix",3,mix)
            glUniform4f(mid["uWindow"],area.u,area.v,area.du,area.dv)
        }else{
            present.begin()
            present.sampler("uFrame",0,if(c.original && paired)shownRaw else out[shownIdx].tex)
            present.sampler("uOriginal",1,if(shownLeft!=null && c.compare)out[1-shownIdx].tex else shownRaw)
            present.sampler("uFaceMask",2,matte.tex)
            // Avoid alternating detail between interpolated and decoded frames.
            val scale=area.width/(w*area.du)
            val superRes=shownLeft==null && Enhancement.UPSCALE.enabled(face.enhancements) && c.on && !c.original &&
                paired && shownFaces>0 && !c.interpolate
            present.f("uUpscale",if(superRes)((scale-1f)*1.6f).coerceIn(0f,1f)*c.amount*.008f else 0f)
            glUniform4f(present["uWindow"],area.u,area.v,area.du,area.dv)
            glUniform4f(present["uDivider"],if(c.compare && paired)area.split else -1f,
                        area.width.toFloat(),area.height.toFloat(),density)
        }
        quad.draw()
        if(debug.active && !debugFailed && paired && !c.original){
            try{
                val renderer=diagnostics?:DebugRenderer(context.assets,density).also{diagnostics=it}
                val now=SystemClock.uptimeMillis()
                val playing=if(inPlace)!frames.captureIdle(now) else running
                val report=DebugReport(shownData,displayed,face,shownFaces,w,h,shownSkin,
                    roleBook?.current!=null,sampleRate.fps(now),playing,finder.ready,c.on && c.amount>0,shotStats,submissionMs)
                renderer.draw(debug,report,area,quad,out[shownIdx],matte,roleTexture,
                    screenW,screenH,panelInset,now,debugRefresh,shownRaw,if(c.compare)area.split else -1f,
                    extraTexture,uploadedExtra)
                debugRefresh=false
            }catch(e:Exception){
                debugFailed=true
                Log.w("Lumina","Diagnostic overlay unavailable",e)
                info("当前设备无法显示调试图层，继续播放")
            }
        }
    }
    override fun onDrawFrame(gl:GL10?){
        if(closed || broken)return
        try{render()}catch(e:Throwable){fail(e)}
    }
    private fun resetTracking(){
        sampleRate.reset()
        if(inPlace)running=false
        debugRefresh=true;shownFaces=0;shownSkin=null;shownData=null
        frames.reset();shots.reset();shotStats.reset();submissionMs=null;lastAnalyze=-1;displayed=-1;count=0
        guide=null;olderGuide=null
        model?.reset();pairValid=false;boosting=false
        waitUntil=-1;waiting=false
    }
    private fun keepDisplayed(){
        if(outputValid)display(false)
        else {glBindFramebuffer(GL_FRAMEBUFFER,0);glClear(GL_COLOR_BUFFER_BIT)}
    }
    // The full source and its prefiltered analysis image always use the
    // same latched texture, crop and transform. No second updateTexImage.
    private fun decodeVideo(dest:Frame,source:CaptureInput?){
        decode.begin(dest);decode.sampler("uVideo",0,oes,true)
        if(source==null)glUniform4f(decode["uSource"],0f,0f,1f,1f)
        else glUniform4f(decode["uSource"],source.u,source.v,source.du,source.dv)
        if(dest===small && w>small.w*2 && h>small.h*2)
            decode.v("uFootprint",.25f/small.w,.25f/small.h)
        else decode.v("uFootprint",0f,0f)
        glUniformMatrix4fv(decode["uTransform"],1,false,transform,0)
        quad.draw()
    }
    // GL thread only. The displayed frame can be one frame behind the decoder.
    // Never sample the composited screen, the beauty pass or a projection.
    fun captureReference(done:(Bitmap?)->Unit){
        val expected=epoch
        if(closed || inPlace || capture!=null){done(null);return}
        queueEvent{
            val bitmap=runCatching{
                if(closed || broken || !outputValid || !hasImage || displayed<0 ||
                    lastEpoch!=expected || epoch!=expected || capture!=null)return@runCatching null
                val source=when(shownRaw){
                    raw.tex->raw
                    previous.tex->previous
                    else->return@runCatching null
                }
                val pixels=direct(w*h*4)
                try{
                    source.bind()
                    source.read(pixels)
                    check(glGetError()==GL_NO_ERROR)
                }finally{glBindFramebuffer(GL_FRAMEBUFFER,0)}
                Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).apply{copyPixelsFromBuffer(pixels)}
            }.getOrNull()
            post{if(!closed)done(bitmap?.takeIf{epoch==expected})}
        }
    }

    private var lastSource:Controls?=null
    private var lastRole:Role?=null
    private var lastPose:ViewPose?=null
    private var personalized:Controls?=null
    private fun controls(src:Controls,role:Role?,pose:ViewPose?):Controls {
        if(role==null || pose==null)return src
        if(src!==lastSource || role!==lastRole || pose!=lastPose){
            lastSource=src;lastRole=role;lastPose=pose
            val look=role.personalize(src.look,pose)
            personalized=if(look===src.look)src else src.copy(look=look)
        }
        return requireNotNull(personalized)
    }
    private fun render(){
        val t=st?:return
        val clock=SystemClock.uptimeMillis()
        val preview=trial
        val photo=preview?.photo
        val book=preview?.book?:RoleStore.book
        val id=epoch;val c=preview?.controls?:strength;val playerRunning=running
        val live=capture
        val next=if(preview==null)requestedDebug else noDiagnostics
        val timing=Diagnostic.TIMING in next
        val started=if(timing)SystemClock.elapsedRealtimeNanos() else 0L
        val debugChanged=next!=debug
        if(debugChanged){
            if(next.active && (!debug.active || (!c.on && next.needsFaces && !debug.needsFaces))){
                lastAnalyze=-1
                if(!inPlace)sampleRate.reset()
            }
            if(!next.active){
                diagnostics?.release();diagnostics=null;debugFailed=false
            }
            if(!timing)submissionMs=null
            debug=next;debugRefresh=true
        }
        val flags=requestedEnhancements
        val segment=Enhancement.SKIN.enabled(flags)
        val segmentNow=segment && (c.on || Diagnostic.SKIN in next)
        if(segmentNow!=requestedSkin){
            lastAnalyze=-1
            requestedSkin=segmentNow
        }
        val analyze=c.on || debug.needsFaces
        if(lastEpoch!=id || lastPhoto!==photo){
            lastPhoto=photo
            lastEpoch=id;hasImage=false;resetTracking()
            if(live!=null || preview!=null)outputValid=false
        }
        if(roleBook!==book){
            roleBook=book
            // Keep the paused decoded frame. Invalidate all cached analysis,
            // interpolation and output before repainting the new selection.
            shots.reset();shotStats.reset();lastAnalyze=-1;count=0;guide=null;olderGuide=null
            outputValid=false;pairValid=false;shownData=null;uploaded=null;model?.reset()
            shownSkin=null;shownFaces=0;debugRefresh=true
        }
        val reader=legacy
        val incoming=pending.getAndSet(false)
        val pixelsIn=if(incoming)reader?.take() else null
        val fresh=if(photo!=null)!hasImage else if(reader==null)incoming else pixelsIn!=null
        if(photo!=null || pixelsIn!=null)hasImage=true
        else if(fresh){
            t.updateTexImage();t.getTransformMatrix(transform);hasImage=true
        }
        if(inPlace && layerSuspended){
            glBindFramebuffer(GL_FRAMEBUFFER,0)
            glClear(GL_COLOR_BUFFER_BIT)
            return
        }
        val size=sourceSize
        val sx=photo?.width ?: live?.videoW ?: size.first
        val sy=photo?.height ?: live?.videoH ?: size.second
        if(!hasImage || sx<=0 || sy<=0){keepDisplayed();return}
        val ratio=if(inPlace)1f else min(1f,1920f/max(sx,sy))
        val nw=max(1,(sx*ratio).roundToInt());val nh=max(1,(sy*ratio).roundToInt())
        val changed=nw!=w || nh!=h
        if(changed){resize(nw,nh);resetTracking()}
        val decoded=(fresh || changed || frames.latest<0) &&
            frames.append(if(reader==null && photo==null)t.timestamp else 0L,clock,playerRunning || inPlace)
        if(decoded){
            serial++
            if(inPlace || debug.active)sampleRate.frame(clock)
            if(inPlace){
                removeCallbacks(drainCapture)
                postDelayed(drainCapture,FrameTimeline.IDLE_MS)
            }
            shots.append();olderGuide=guide;guide=null
            val swap=previous;previous=raw;raw=swap
            if(photo!=null){
                glBindTexture(GL_TEXTURE_2D,raw.tex)
                android.opengl.GLUtils.texSubImage2D(GL_TEXTURE_2D,0,0,0,photo)
            }else if(pixelsIn!=null){
                glBindTexture(GL_TEXTURE_2D,raw.tex)
                glTexSubImage2D(GL_TEXTURE_2D,0,0,0,nw,nh,GL_RGBA,GL_UNSIGNED_BYTE,pixelsIn)
            }else decodeVideo(raw,live)
        }
        val playing=if(inPlace)!frames.captureIdle(clock) else playerRunning
        // Suppress redundant inference repaints while sharing is advancing.
        // The idle draw reenables the same late-result callback as pause.
        if(inPlace)running=playing
        if(!playing)frames.drain()
        val target=frames.target
        val input=if(frames.usePrevious)previous else raw
        if(analyze && lastAnalyze!=serial && (decoded || !playing || waiting || lastAnalyze<0)){
            // Read once. When inference is busy the small image still provides
            // motion for the displayed frame, without queueing obsolete work.
            var buffer=finder.acquire(small.w,small.h)
            if(buffer!=null || guide==null){
                val pixels=buffer?:scratch
                if(inPlace && guide!=null){
                    // The detector was busy when this frame arrived. Submit
                    // the pixels paired with its guide, even after a redraw.
                    pixels.put(scratch.duplicate().apply{rewind()}).rewind()
                }else{
                    if(inPlace)decodeVideo(small,live)
                    else {copy.begin(small);copy.sampler("uSrc",0,raw.tex);quad.draw()}
                    small.read(pixels)
                }
                val snapshot=guide?:Guide.video(pixels,small.w,small.h)
                // A cut belongs to the newly decoded texture, not the
                // previous one being shown during this render pass.
                if(guide==null && SceneBoundary.changed(olderGuide,snapshot)){
                    shots.cut()
                    if(buffer==null){
                        buffer=finder.acquire(small.w,small.h,priority=true)
                        buffer?.put(pixels.duplicate().apply{rewind()})?.rewind()
                    }
                }
                guide=snapshot
                if(buffer!=null){
                    finder.analyze(buffer,small.w,small.h,shots.latest,frames.latest,snapshot,book,debug.active,segmentNow)
                    lastAnalyze=serial
                }
            }
        }
        val shot=shots.forFrame(frames.usePrevious)
        if(shot!=shownShot){
            // Never interpolate across a cut, even when no face is visible.
            pairValid=false;model?.reset();shownShot=shot
        }
        val data=if(analyze)finder.results?.forFrame(shot,target) else null
        if(c.on && !c.original && data==null && displayed<0){
            if(waitUntil<0L){
                waitUntil=clock+350
                postDelayed({if(!closed && waiting)requestRender()},355)
            }
            if(clock<waitUntil){
                waiting=true
                // Cover a completion racing the volatile flag above.
                if(finder.results?.forFrame(shot,target)!=null)requestRender()
                keepDisplayed();return
            }
        }
        waiting=false
        val moving=target!=displayed
        if(!c.motion){unavailable=false;slow=0}
        if(!c.interpolate || !playing || speed>1.05f){
            pairValid=false;boosting=false;model?.reset()
        }
        // Reuse the matched pair on pan, zoom, comparison and long press.
        // A newly available detection for the paused frame still repaints it.
        val roleSkin=finder.roles.matteFor(data?.match?.token,target)
        fun general(i:Int)=if(segment && data?.match==null)
            face.visibleTracks[i]?.slot?.at(target) else null
        val adjusted=controls(c,book?.current,data?.match?.pose)
        val left=preview?.left
        val last=shownControls
        val smartChanged=flags!=face.enhancements
        face.enhancements=flags
        if(smartChanged){pairValid=false;model?.reset()}
        if(!smartChanged && !debugChanged && !moving && outputValid && (roleSkin?:general(0))===uploaded &&
           general(1)===uploadedExtra && data===shownData && last!=null &&
           shownLeft==left && last.look==adjusted.look && last.amount==c.amount && last.on==c.on && shownRaw==input.tex){
            display(false);return
        }
        val targetGuide=if(frames.usePrevious)olderGuide else guide
        // The screen can redraw without the selected video advancing. Only
        // reuse detection time for a still image, allowing minor codec noise.
        val unchanged=live!=null && data?.guide!=null && targetGuide!=null &&
            (!inPlace || data.faces.isNotEmpty()) &&
            data.guide.sameStill(targetGuide)
        val valid=analyze && data!=null && face.update(data,if(unchanged)data.time else target,
            w,h,adjusted.effective,if(unchanged)data.guide else targetGuide,
            preview!=null || book?.current?.plans?.active!=null)
        count=if(!finder.ready)-1 else if(valid)face.nf else 0
        val interval=if(displayed<0)0 else target-displayed
        if(moving && out.size>1)shownIdx=1-shownIdx
        // Resolve masks after track sorting, not in detector output order.
        val skin=roleSkin?:general(0)
        shownLeft=left
        if(left!=null){
            // Interpolation is off in the editor. Use its spare output for
            // the pinned plan, keeping the decoded texture for long press.
            val pose=data?.match?.pose
            val other=if(pose==null)left else book?.current?.personalize(left,pose)?:left
            val before=c.copy(look=other)
            if(valid)face.setStrengths(before.effective)
            paint(out[1-shownIdx],before,valid,input,skin,null,target)
            if(valid)face.setStrengths(adjusted.effective)
        }
        paint(out[shownIdx],adjusted,valid,input,skin,general(1),target)
        // GL thread elapsed time through submission of the beauty pass.
        // Do not force a GPU flush, or include interpolation and the HUD.
        if(timing && moving){
            val ms=(SystemClock.elapsedRealtimeNanos()-started)/1_000_000f
            submissionMs=submissionMs?.let{it+.16f*(ms-it)}?:ms
        }
        shownFaces=if(valid)face.nf else 0
        if(analyze)shotStats.record(shot,target,valid) else shotStats.reset()
        shownSkin=if(valid)skin else null
        shownRaw=input.tex;shownControls=adjusted;shownData=data
        outputValid=true
        displayed=target
        var middle=false
        if(!inPlace && moving && c.interpolate && model!=null && !unavailable && playing && speed<=1.05f){
            if(!pairValid || interval !in 27..88){model?.reset();pairValid=false}
            if(interval>=27 || interval<=0){
                middle=interpolate(clock,input) && pairValid
                pairValid=true
            }
        }
        display(middle)
        if(inPlace && notifiedEpoch!=id){
            // Reveal only after the first complete frame of this generation,
            // including an unmodified frame when no valid face is available.
            notifiedEpoch=id
            postOnAnimation{if(!closed && epoch==id && !layerSuspended)onLayerReady?.invoke(id)}
        }
        if(moving){
            boosting=middle
            if(middle){
                val saved=serial
                postDelayed({if(!closed && serial==saved)requestRender()},(interval/2).coerceIn(10L,30L))
            }
        }
    }
}
