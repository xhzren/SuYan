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
           private val priority:Boolean=false,private val packed:Boolean=false):GLSurfaceView(context), GLSurfaceView.Renderer {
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
    @Volatile private var mode:Sharing?=null
    @Volatile private var requestedDelay=0
    @Volatile internal var captureHidden=false
    private var bufferInfo:String?=null
    private var appliedDelay=0
    private var delay:ProjectionDelay?=null
    private var bufferFailed=false
    private var dueAt:Long?=null
    private val drainDelay=Runnable{if(!closed)requestRender()}
    private fun wakeAt(due:Long?){
        if(due==dueAt)return
        removeCallbacks(drainDelay)
        dueAt=due
        if(due!=null && !closed)postDelayed(drainDelay,max(0L,due-SystemClock.uptimeMillis()))
    }
    internal fun bindSharing(sharing:Sharing){
        mode=sharing
        requestedDelay=context.captureDelay(sharing)
    }
    private fun clearDelay(){
        wakeAt(null)
        delay?.close();delay=null
        bufferInfo=null
    }
    private fun buffer():ProjectionDelay?{
        if(appliedDelay<=0 || bufferFailed)return null
        delay?.let{return it}
        val memory=context.getSystemService(android.app.ActivityManager::class.java)
        val budget=if(memory.isLowRamDevice)40 else (memory.memoryClass/2).coerceIn(48,128)
        val plan=BufferBudget(w,h,appliedDelay,budget)
        check(plan.capacity<=plan.limit)
        // Real-time previews normally have only one source. A delay can
        // be enabled at runtime and must unpack into a separate texture.
        if(previous===raw)previous=Frame(w,h).also{fbos.add(it)}
        return ProjectionDelay(context.assets,quad,plan).also{delay=it}
    }
    private fun bufferError(e:Exception){
        Log.w("Lumina","Projection buffer unavailable",e)
        clearDelay()
        bufferFailed=true
        info("当前设备无法分配延迟缓冲，已切换到无缓冲预览")
    }
    private val pending=AtomicBoolean()
    private val transform=FloatArray(16)
    private val face=FaceMesh(requireFace=inPlace)
    private val whitening=WhiteningMotion()
    private lateinit var finder:Portrait
    private var oes=0
    @Volatile private var st:SurfaceTexture?=null
    @Volatile private var capture:CaptureInput?=null
    @Volatile private var legacy:LegacyCapture?=null
    internal var onLayerReady:((Int)->Unit)?=null
    // Exact GL viewport/UVs after both capture and render resolution limits.
    @Volatile internal var captureCrop:Crop?=null
        private set
    @Volatile private var receivedEpoch=-1
    internal val receivedCapture get()=receivedEpoch==epoch
    internal val layerEpoch get()=epoch
    @Volatile internal var layerSuspended=true
    internal val sampleRate=SampleRate()
    private var notifiedEpoch=-1
    private var askedPriority=false
    private val drainCapture=Runnable{if(!closed && !captureHidden && (!inPlace || !layerSuspended))requestRender()}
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
        legacy=if(Build.VERSION.SDK_INT<=28 && mode==Sharing.SCREEN_REGION)LegacyCapture(input,{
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
        mode?.let{requestedDelay=context.captureDelay(it)}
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
    private lateinit var effect:BeautyPass
    private lateinit var copy:Pass
    private lateinit var mid:Pass
    private lateinit var raw:Frame
    private lateinit var previous:Frame
    private lateinit var small:Frame
    private lateinit var flowInput:Frame
    private lateinit var out:Array<Frame>
    private val fbos=ArrayList<Frame>()
    private var requestedSkin=false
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
        if(!packed)finder=Portrait(context,::info){if(!closed && (!running || waiting || lastAnalyze<0))requestRender()}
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
        removeCallbacks(drainDelay)
        cancelCaptureCallbacks()
        legacy?.close()
        RoleStore.unwatch(roleChanged)
        smartPrefs.unregisterOnSharedPreferenceChangeListener(smartListener)
        debugPrefs.unregisterOnSharedPreferenceChangeListener(debugListener)
        if(!packed)finder.close()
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
            // EGL context loss invalidates all old texture and program names.
            delay=null;wakeAt(null);bufferInfo=null
            diagnostics=null;debugFailed=false
            fbos.clear();w=0;h=0;hasImage=false;outputValid=false;pending.set(false)
            quad=Quad()
            fun pass(n:String)=Pass(context.assets,n)
            decode=pass("DECODE");present=pass("PRESENT");copy=pass("COPY_FRAG")
            mid=pass("MID")
            field=texture();mix=texture()
            effect=BeautyPass(context.assets,quad,copy,face)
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
                if(packed || !strength.on || finder.ready || SystemClock.uptimeMillis()>=deadline)attach(sink)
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
        val projection=capture!=null
        if(projection){
            val limit=IntArray(1)
            glGetIntegerv(GL_MAX_TEXTURE_SIZE,limit,0)
            check(max(w,h)<=limit[0]){"Shared application exceeds the GPU texture limit"}
        }
        raw=frame(w,h)
        // Small-window playback neither delays by a frame nor interpolates.
        // Keep one full-size input/output pair until a timed buffer is needed.
        previous=if(packed || (projection && !inPlace))raw else frame(w,h)
        out=Array(if(projection || packed)1 else 2){frame(w,h)}
        shownIdx=0
        val s=min(1f,480f/max(w,h))
        val x=max(4,(w*s).roundToInt());val y=max(4,(h*s).roundToInt())
        small=frame(x,y)
        scratch=direct(x*y*4)
        outputValid=false
        effect.resize(x,y,::frame)
        flowInput=frame(48,48)
        lastAnalyze=-1;pairValid=false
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
        if(screenW<=0 || screenH<=0)return
        val c=trial?.controls?:strength
        val paired=displayed>=0 && shownRaw!=0
        val mode=if(paired)c.mode else Comparison.OFF
        val size=VideoSizePx(screenW,max(1,screenH-panelInset),w,h,mode==Comparison.DUAL)
        val area=if(intermediate && c.interpolate){
            val crop=size.crop(window,fill=fillScreen)
            glBindFramebuffer(GL_FRAMEBUFFER,0)
            glClear(GL_COLOR_BUFFER_BIT)
            glViewport(crop.left,screenH-crop.top-crop.height,crop.width,crop.height)
            mid.begin();mid.sampler("uA",0,out[1-shownIdx].tex);mid.sampler("uB",1,out[shownIdx].tex)
            mid.sampler("uFlow",2,field);mid.sampler("uMix",3,mix)
            glUniform4f(mid["uWindow"],crop.u,crop.v,crop.du,crop.dv)
            quad.draw()
            crop
        }else{
            val superRes=shownLeft==null && Enhancement.UPSCALE.enabled(face.enhancements) && c.on && !c.original &&
                paired && shownFaces>0 && !c.interpolate
            val original=if(shownLeft!=null && c.compare)out[1-shownIdx].tex else shownRaw
            present.present(quad,size,window,mode,original,if((c.original || (packed && !c.on)) && paired)shownRaw else out[shownIdx].tex,
                effect.matte.tex,density,if(superRes)c.amount*.008f else 0f,fillScreen,inset=panelInset,preview=capture!=null && !inPlace)
        }
        if(capture!=null)captureCrop=area
        if(debug.active && !debugFailed && paired && !c.original){
            try{
                val renderer=diagnostics?:DebugRenderer(context.assets,density).also{diagnostics=it}
                val now=SystemClock.uptimeMillis()
                val playing=if(inPlace || delay!=null)!frames.captureIdle(now) || delay?.next!=null else running
                val report=DebugReport(shownData,displayed,face,shownFaces,w,h,shownSkin,
                    roleBook?.current!=null,sampleRate.fps(now),playing,finder.ready,c.on && c.amount>0,shotStats,submissionMs,bufferInfo)
                renderer.draw(debug,report,area,quad,out[shownIdx],effect.matte,effect.roleTexture,
                    screenW,screenH,panelInset,now,debugRefresh,shownRaw,if(mode==Comparison.AXIS)area.split else -1f,
                    effect.extraTexture,effect.uploadedExtra)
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
        whitening.reset()
        clearDelay()
        bufferFailed=false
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
    // The worker has already performed all inference and the beauty pass.
    // Unpack the matched pair only. Repainting or panning must not run a
    // second beauty pass or advance either half independently.
    private fun showPacked(stream:SurfaceTexture){
        if(lastEpoch!=epoch){
            lastEpoch=epoch
            outputValid=false;hasImage=false;displayed=-1
        }
        val fresh=pending.getAndSet(false)
        if(fresh){
            stream.updateTexImage()
            stream.getTransformMatrix(transform)
            hasImage=true
        }
        val (sx,sy)=sourceSize
        if(hasImage && sx>0 && sy>0 && (fresh || !outputValid || sx!=w || sy!=h)){
            if(sx!=w || sy!=h)resize(sx,sy)
            val dx=if(w>h)1f else .5f
            val dy=if(w>h).5f else 1f
            fun unpack(target:Frame,x:Float,y:Float){
                decode.begin(target);decode.sampler("uVideo",0,oes,true)
                glUniform4f(decode["uSource"],x,y,dx,dy)
                decode.v("uFootprint",0f,0f)
                glUniformMatrix4fv(decode["uTransform"],1,false,transform,0)
                quad.draw()
            }
            unpack(raw,0f,0f)
            unpack(out[shownIdx],1f-dx,1f-dy)
            shownRaw=raw.tex
            displayed=stream.timestamp/1_000_000L
            outputValid=true
        }
        keepDisplayed()
    }

    private fun render(){
        val t=st?:return
        if(packed)return showPacked(t)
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
        if(live!=null && (requestedDelay!=appliedDelay || (delay!=null && roleBook!==book))){
            appliedDelay=requestedDelay
            resetTracking()
            outputValid=false
        }
        if(roleBook!==book){
            roleBook=book
            // Keep the paused decoded frame. Invalidate all cached analysis,
            // interpolation and output before repainting the new selection.
            shots.reset();shotStats.reset();lastAnalyze=-1;count=0;guide=null;olderGuide=null
            outputValid=false;pairValid=false;shownData=null;effect.uploaded=null;model?.reset()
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
        if(captureHidden || (inPlace && layerSuspended)){
            hasImage=false
            glBindFramebuffer(GL_FRAMEBUFFER,0)
            glClear(GL_COLOR_BUFFER_BIT)
            return
        }
        if(live!=null && fresh && receivedEpoch!=id)receivedEpoch=id
        val size=sourceSize
        val sx=photo?.width ?: live?.videoW ?: size.first
        val sy=photo?.height ?: live?.videoH ?: size.second
        if(!hasImage || sx<=0 || sy<=0){keepDisplayed();return}
        val ratio=renderScale(sx,sy,live!=null)
        val nw=max(1,(sx*ratio).roundToInt());val nh=max(1,(sy*ratio).roundToInt())
        val changed=nw!=w || nh!=h
        if(changed){resetTracking();resize(nw,nh)}
        val buffered=try{buffer()}catch(e:Exception){bufferError(e);null}
        val autoFrame=inPlace && appliedDelay<0
        val decoded=(fresh || changed || frames.latest<0) &&
            frames.append(if(reader==null && photo==null)t.timestamp else 0L,clock,if(live!=null)autoFrame else playerRunning)
        if(decoded){
            serial++
            if(inPlace || debug.active)sampleRate.frame(clock)
            if(inPlace || buffered!=null){
                removeCallbacks(drainCapture)
                postDelayed(drainCapture,FrameTimeline.IDLE_MS)
            }
            shots.append();olderGuide=guide;guide=null
            // In timed mode previous is the stable, unpacked display texture.
            // A settings change can requeue a paused source without relatching.
            if(buffered==null && (reader==null || pixelsIn!=null)){
                val swap=previous;previous=raw;raw=swap
            }
            if(photo!=null){
                glBindTexture(GL_TEXTURE_2D,raw.tex)
                android.opengl.GLUtils.texSubImage2D(GL_TEXTURE_2D,0,0,0,photo)
            }else if(pixelsIn!=null){
                glBindTexture(GL_TEXTURE_2D,raw.tex)
                glTexSubImage2D(GL_TEXTURE_2D,0,0,0,nw,nh,GL_RGBA,GL_UNSIGNED_BYTE,pixelsIn)
            }else if(reader==null)decodeVideo(raw,live)
        }
        val playing=if(inPlace || buffered!=null)!frames.captureIdle(clock) else playerRunning
        // Suppress redundant inference repaints while sharing is advancing.
        // The idle draw reenables the same late-result callback as pause.
        if(inPlace)running=playing
        if(!playing)frames.drain()
        if(timing && live!=null && buffered==null){
            val age=frames.latest-frames.target
            bufferInfo=if(bufferFailed)"延迟缓冲不可用" else "缓冲 $age ms · "+if(autoFrame)"自动一帧" else "无缓冲"
        }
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
                    if(live!=null && reader==null)decodeVideo(small,live)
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
                    finder.analyze(buffer,small.w,small.h,shots.latest,frames.latest,snapshot,book,debug.active,segmentNow,buffered?.history)
                    lastAnalyze=serial
                }
            }
        }
        val stamp=if(buffered!=null){
            val nextFrame=if(decoded)CaptureStamp(clock,frames.latest,shots.latest,guide) else null
            val result=try{buffered.step(clock,nextFrame,raw,previous)}
            catch(e:Exception){
                bufferError(e)
                outputValid=false
                requestRender();keepDisplayed();return
            }
            wakeAt(buffered.next)
            bufferInfo=buffered.stats
            if(result==null){keepDisplayed();return}
            result
        }else null
        val target=stamp?.time?:frames.target
        val input=if(stamp!=null || frames.usePrevious)previous else raw
        val shot=stamp?.shot?:shots.forFrame(frames.usePrevious)
        if(shot!=shownShot){
            // Never interpolate across a cut, even when no face is visible.
            pairValid=false;model?.reset();shownShot=shot
        }
        val data=if(!analyze)null else if(buffered!=null)buffered.history.sample(shot,target)
            else finder.results?.forFrame(shot,target)
        if(buffered==null && c.on && !c.original && data==null && displayed<0){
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
        val token=data?.match?.token
        val roleSkin=if(buffered!=null)buffered.history.skin(token,target) else finder.roles.matteFor(token,target)
        fun general(i:Int)=if(segment && data?.match==null)
            face.visibleTracks[i]?.slot?.let{if(buffered!=null)buffered.history.skin(it,target) else it.at(target)} else null
        val adjusted=controls(c,book?.current,data?.match?.pose)
        val left=preview?.left
        val last=shownControls
        val smartChanged=flags!=face.enhancements
        face.enhancements=flags
        if(smartChanged){pairValid=false;model?.reset()}
        if(!smartChanged && !debugChanged && !moving && outputValid && (roleSkin?:general(0))===effect.uploaded &&
           general(1)===effect.uploadedExtra && data===shownData && last!=null &&
           shownLeft==left && last.look==adjusted.look && last.amount==c.amount && last.on==c.on && shownRaw==input.tex){
            display(false);return
        }
        val targetGuide=if(stamp!=null)stamp.guide else if(frames.usePrevious)olderGuide else guide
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
        val extra=general(1)
        // Share the same clock and colour hints between the two sides.
        val white=if(data!=null && photo==null && c.on && (adjusted.effective.light>0f || left!=null))
            whitening.frame(data,target,targetGuide,face,valid,skin.whiteHint(target),extra.whiteHint(target))
        else {whitening.reset();null}
        shownLeft=left
        if(left!=null){
            // Interpolation is off in the editor. Use its spare output for
            // the pinned plan, keeping the decoded texture for long press.
            val pose=data?.match?.pose
            val other=if(pose==null)left else book?.current?.personalize(left,pose)?:left
            val before=c.copy(look=other)
            if(valid)face.setStrengths(before.effective)
            effect.paint(out[1-shownIdx],before,valid,input,skin,null,target,white=white)
            if(valid)face.setStrengths(adjusted.effective)
        }
        effect.paint(out[shownIdx],adjusted,valid,input,skin,extra,target,debug.graphics,white)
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
        if(live==null && moving && c.interpolate && model!=null && !unavailable && playing && speed<=1.05f){
            if(!pairValid || interval !in 27..88){model?.reset();pairValid=false}
            if(interval>=27 || interval<=0){
                middle=interpolate(clock,input) && pairValid
                pairValid=true
            }
        }
        display(middle)
        if(live!=null && notifiedEpoch!=id){
            // Reveal only after the first complete frame of this generation,
            // including an unmodified frame when no valid face is available.
            notifiedEpoch=id
            postOnAnimation{
                if(!closed && epoch==id && !captureHidden && (!inPlace || !layerSuspended))
                    onLayerReady?.invoke(id)
            }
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
