package cn.lumina.player

import android.content.Context
import android.opengl.GLSurfaceView
import android.opengl.GLES30.*
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.graphics.SurfaceTexture
import android.os.*
import android.view.Surface
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.*

class Film(context:Context, private val attach:(Surface)->Unit, private val notice:(String)->Unit,
           private val failed:()->Unit, private val inPlace:Boolean=false,
           private val priority:Boolean=false):GLSurfaceView(context), GLSurfaceView.Renderer {
    @Volatile private var closed=false
    @Volatile private var broken=false
    @Volatile var running=false
    @Volatile var speed=1f
    @Volatile var strength=Controls(Look())
    @Volatile var sourceSize=Pair(0,0)
    @Volatile var count=-1
    @Volatile var boosting=false
    @Volatile private var epoch=0
    private val pending=AtomicBoolean()
    private val transform=FloatArray(16)
    private val face=FaceMesh(live=inPlace)
    private lateinit var finder:Portrait
    private var oes=0
    @Volatile private var st:SurfaceTexture?=null
    @Volatile private var capture:CaptureInput?=null
    @Volatile private var legacy:LegacyCapture?=null
    internal var onLayerReady:((Int)->Unit)?=null
    internal val layerEpoch get()=epoch
    @Volatile internal var layerSuspended=true
    internal val sampleRate=SampleRate()
    private val pace=LivePace()
    private val motionGate=LiveMotion()
    private var notifiedEpoch=-1
    private var lastInput=-1L
    private var askedPriority=false
    private val expire=Runnable{if(!closed)requestRender()}
    private var nextCaptureFrame=0L
    private var scheduled=false
    private val drawCapture=Runnable{
        scheduled=false
        if(!closed && !broken){
            nextCaptureFrame=SystemClock.uptimeMillis()+(if(inPlace)pace.interval else 33)
            pending.set(true)
            requestRender()
        }
    }

    // Called while the virtual display is detached. Both the buffer and the
    // GL crop must describe the same projection before the producer starts.
    internal fun prepareCapture(input:CaptureInput,surface:Surface):Surface{
        legacy?.close()
        removeCallbacks(drawCapture)
        scheduled=false
        pending.set(false)
        st?.setDefaultBufferSize(input.bufferW,input.bufferH)
        capture=input
        legacy=if(Build.VERSION.SDK_INT<=28)LegacyCapture(input,{
            if(!closed && !pending.getAndSet(true))requestRender()
        },::fail) else null
        flush()
        return legacy?.surface ?: surface
    }
    private var surface:Surface?=null
    private var screenW=1
    private var screenH=1
    private var w=0;private var h=0
    private val frames=FrameTimeline()
    private var generation=0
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
    private var field=0
    private var mix=0

    private fun info(msg:String){post{if(!closed)notice(msg)}}
    init{
        if(inPlace){
            setZOrderOnTop(true)
            holder.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
        }
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8,8,8,8,0,0)
        preserveEGLContextOnPause=true
        setRenderer(this)
        renderMode=RENDERMODE_WHEN_DIRTY
        finder=Portrait(context,::info){if(!closed && !inPlace && (!running || waiting || lastAnalyze<0))requestRender()}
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
        removeCallbacks(expire)
        removeCallbacks(drawCapture)
        legacy?.close()
        finder.close()
        queueEvent {
            st?.setOnFrameAvailableListener(null)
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
            fbos.clear();w=0;h=0;hasImage=false;outputValid=false;pending.set(false)
            quad=Quad()
            fun pass(n:String)=Pass(context.assets,n)
            decode=pass("DECODE");present=pass("PRESENT");copy=pass("COPY_FRAG")
            shrink=pass("DOWN_FRAG");box=pass("BOX_FRAG");coeff=pass("AB_FRAG");pores=pass("NEIGHBOURS")
            mask=pass("MASK_FRAG");beauty=pass("FINAL_FRAG");mid=pass("MID")
            field=texture();mix=texture()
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
            glClearColor(0f,0f,0f,if(inPlace)0f else 1f)
            Log.i("Lumina","Video shaders ready")
        }catch(e:Throwable){fail(e)}
    }
    override fun onSurfaceChanged(gl:GL10?,width:Int,height:Int){
        screenW=width;screenH=height
    }
    private fun resize(width:Int,height:Int){
        fbos.forEach{it.free()};fbos.clear()
        w=width;h=height
        fun frame(x:Int,y:Int,fp:Boolean=false)=Frame(x,y,fp).also{fbos.add(it)}
        raw=frame(w,h)
        if(inPlace){
            // No interpolation or delayed video copy in this mode.
            previous=raw
            out=arrayOf(frame(w,h))
        }else{
            previous=frame(w,h);out=Array(2){frame(w,h)}
        }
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
    private fun paint(o:Frame,c:Controls,valid:Boolean,raw:Frame,clip:Box?=null){
        val p=c.effective
        if(!valid || !c.on || c.amount==0){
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
            glUniform4fv(get("uContent"),1,face.content,0)
            v("uSrcSize",w.toFloat(),h.toFloat());v("uOutTexel",1f/w,1f/h)
            f("uSmooth",p.smooth);f("uWhiten",p.light);f("uRuddy",p.blush);f("uLip",p.lips)
            f("uSharpen",p.detail)
            i("uEyeStyle",p.eye.code)
            i("uLipStyle",p.makeup.lip.code)
            i("uBlushStyle",p.makeup.blush.code)
            i("uContourStyle",p.makeup.contour.code)
            i("uLayer",if(inPlace)1 else 0)
            i("uExtended",if(p.extended)1 else 0)
            glUniform4fv(get("uAdjust[0]"),6,p.uniforms,0)
            glUniform4fv(get("uFeatures[0]"),face.nf*2,face.features,0)
            i("uFaceCount",face.nf)
            glUniform4fv(get("uEyes[0]"),face.nf*2,face.eyes,0)
            if(p.eye.followsLids)glUniform4fv(get("uLids[0]"),face.nf*2,face.lids,0)
            glUniform4fv(get("uPose[0]"),face.nf*4,face.pose,0)
            if(clip!=null){
                glClear(GL_COLOR_BUFFER_BIT)
                glEnable(GL_SCISSOR_TEST)
                glScissor(clip.x,clip.y,clip.w,clip.h)
            }
            quad.draw()
            if(clip!=null)glDisable(GL_SCISSOR_TEST)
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
        val c=strength
        // After a seek the cached beauty buffer may outlive its source texture.
        val paired=displayed>=0 && shownRaw!=0
        if(intermediate && c.interpolate){
            mid.begin();mid.sampler("uA",0,out[1-shownIdx].tex);mid.sampler("uB",1,out[shownIdx].tex)
            mid.sampler("uFlow",2,field);mid.sampler("uMix",3,mix)
            glUniform4f(mid["uWindow"],area.u,area.v,area.du,area.dv)
        }else{
            present.begin()
            present.sampler("uFrame",0,if(c.original && paired)shownRaw else out[shownIdx].tex)
            present.sampler("uOriginal",1,shownRaw)
            glUniform4f(present["uWindow"],area.u,area.v,area.du,area.dv)
            glUniform4f(present["uDivider"],if(c.compare && paired)area.split else -1f,
                        area.width.toFloat(),area.height.toFloat(),density)
        }
        quad.draw()
    }
    override fun onDrawFrame(gl:GL10?){
        if(closed || broken)return
        try{render()}catch(e:Throwable){fail(e)}
    }
    private fun resetTracking(){
        motionGate.reset();sampleRate.reset();lastInput=-1
        frames.reset();generation++;lastAnalyze=-1;displayed=-1;count=0
        guide=null;olderGuide=null
        model?.reset();pairValid=false;boosting=false
        waitUntil=-1;waiting=false
    }
    private fun keepDisplayed(){
        if(outputValid)display(false)
        else {glBindFramebuffer(GL_FRAMEBUFFER,0);glClear(GL_COLOR_BUFFER_BIT)}
    }
    // Read only the detector-sized projection before issuing any full-size
    // passes. No RGB copy of the application is ever presented to the user.
    private fun decodeLayer(dest:Frame,source:CaptureInput){
        decode.begin(dest);decode.sampler("uVideo",0,oes,true)
        glUniform4f(decode["uSource"],source.u,source.v,source.du,source.dv)
        if(dest===small && source.videoW>small.w*2 && source.videoH>small.h*2)
            decode.v("uFootprint",.25f/small.w,.25f/small.h)
        else decode.v("uFootprint",0f,0f)
        glUniformMatrix4fv(decode["uTransform"],1,false,transform,0)
        quad.draw()
    }
    private fun drawLayer(source:CaptureInput,fresh:Boolean,clock:Long,c:Controls,id:Int){
        if(fresh){
            serial++
            lastInput=clock
            sampleRate.frame(clock)
            removeCallbacks(expire)
            postDelayed(expire,900)
            decodeLayer(small,source)
            small.read(scratch)
            guide=Guide.from(scratch,small.w,small.h)
        }
        val snapshot=guide
        val time=frames.latest
        if(snapshot!=null && lastAnalyze!=serial && clock-lastInput<900){
            finder.acquire(small.w,small.h)?.let{buffer->
                buffer.put(scratch.duplicate().apply{rewind()}).rewind()
                finder.analyze(buffer,small.w,small.h,generation,time,snapshot)
                lastAnalyze=serial
            }
        }
        val data=finder.results?.forFrame(generation,time)
        val valid=snapshot!=null && data!=null && clock-lastInput<900 &&
            c.on && c.amount>0 && face.update(data,time,w,h,c.effective,snapshot)
        val bounds=if(valid)faceBounds(face.pose,face.nf,w,h) else null
        val moving=if(bounds!=null && snapshot!=null){
            fun gx(x:Int)=x*snapshot.w/w
            fun gy(y:Int)=y*snapshot.h/h
            motionGate.moving(snapshot,Box(gx(bounds.x),gy(bounds.y),
                max(1,gx(bounds.w)),max(1,gy(bounds.h))),clock)
        }else false
        if(bounds!=null && moving){
            decodeLayer(raw,source)
            paint(out[0],c,true,raw,bounds)
            shownIdx=0
            count=face.nf
            display(false)
        }else{
            count=0
            glBindFramebuffer(GL_FRAMEBUFFER,0)
            glClear(GL_COLOR_BUFFER_BIT)
        }
        if(fresh){
            pace.measured(SystemClock.uptimeMillis()-clock)
            if(notifiedEpoch!=id){
                notifiedEpoch=id
                post{if(!closed && epoch==id)onLayerReady?.invoke(id)}
            }
        }
    }
    private fun render(){
        val t=st?:return
        val clock=SystemClock.uptimeMillis()
        val id=epoch;val c=strength;val playing=running
        val live=capture
        if(lastEpoch!=id){
            lastEpoch=id;hasImage=false;resetTracking()
            if(live!=null)outputValid=false
        }
        val reader=legacy
        val incoming=pending.getAndSet(false)
        val pixelsIn=if(incoming)reader?.take() else null
        val fresh=if(reader==null)incoming else pixelsIn!=null
        if(pixelsIn!=null)hasImage=true
        else if(fresh){
            t.updateTexImage();t.getTransformMatrix(transform);hasImage=true
        }
        if(inPlace && layerSuspended){
            glBindFramebuffer(GL_FRAMEBUFFER,0)
            glClear(GL_COLOR_BUFFER_BIT)
            return
        }
        val size=sourceSize
        val sx=live?.videoW ?: size.first
        val sy=live?.videoH ?: size.second
        if(!hasImage || sx<=0 || sy<=0){keepDisplayed();return}
        val ratio=if(inPlace)1f else min(1f,1920f/max(sx,sy))
        val nw=max(1,(sx*ratio).roundToInt());val nh=max(1,(sy*ratio).roundToInt())
        val changed=nw!=w || nh!=h
        if(changed){resize(nw,nh);resetTracking()}
        val decoded=(fresh || changed || frames.latest<0) && frames.append(if(reader==null)t.timestamp else 0L,clock,playing)
        if(inPlace && live!=null){
            drawLayer(live,decoded,clock,c,id)
            return
        }
        if(decoded){
            serial++
            olderGuide=guide;guide=null
            val swap=previous;previous=raw;raw=swap
            if(pixelsIn!=null){
                glBindTexture(GL_TEXTURE_2D,raw.tex)
                glTexSubImage2D(GL_TEXTURE_2D,0,0,0,nw,nh,GL_RGBA,GL_UNSIGNED_BYTE,pixelsIn)
            }else{
                decode.begin(raw);decode.sampler("uVideo",0,oes,true)
                if(live==null)glUniform4f(decode["uSource"],0f,0f,1f,1f)
                else glUniform4f(decode["uSource"],live.u,live.v,live.du,live.dv)
                glUniformMatrix4fv(decode["uTransform"],1,false,transform,0);quad.draw()
            }
        }
        if(!playing)frames.drain()
        val target=frames.target
        val input=if(frames.usePrevious)previous else raw
        if(c.on && lastAnalyze!=serial && (decoded || !playing || waiting || lastAnalyze<0)){
            // Read once. When inference is busy the small image still provides
            // motion for the displayed frame, without queueing obsolete work.
            val buffer=finder.acquire(small.w,small.h)
            if(buffer!=null || guide==null){
                val pixels=buffer?:scratch
                copy.begin(small);copy.sampler("uSrc",0,raw.tex);quad.draw()
                small.read(pixels)
                val snapshot=guide?:Guide.from(pixels,small.w,small.h)
                guide=snapshot
                if(buffer!=null){
                    finder.analyze(buffer,small.w,small.h,generation,frames.latest,snapshot)
                    lastAnalyze=serial
                }
            }
        }
        val data=finder.results?.forFrame(generation,target)
        if(c.on && !c.original && data==null && displayed<0){
            if(waitUntil<0L){
                waitUntil=clock+350
                postDelayed({if(!closed && waiting)requestRender()},355)
            }
            if(clock<waitUntil){
                waiting=true
                // Cover a completion racing the volatile flag above.
                if(finder.results?.forFrame(generation,target)!=null)requestRender()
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
        val last=shownControls
        if(!moving && outputValid && data===shownData && last!=null &&
           last.look==c.look && last.amount==c.amount && last.on==c.on && shownRaw==input.tex){
            display(false);return
        }
        val targetGuide=if(frames.usePrevious)olderGuide else guide
        // The screen can redraw without the selected video advancing. Only
        // reuse detection time for a still image, allowing minor codec noise.
        val unchanged=live!=null && data?.guide!=null && targetGuide!=null &&
            data.guide.sameStill(targetGuide)
        val valid=c.on && data!=null && face.update(data,if(unchanged)data.time else target,
            w,h,c.effective,if(unchanged)data.guide else targetGuide)
        count=if(!finder.ready)-1 else if(valid)face.nf else 0
        val interval=if(displayed<0)0 else target-displayed
        if(moving)shownIdx=1-shownIdx
        paint(out[shownIdx],c,valid,input)
        shownRaw=input.tex;shownControls=c;shownData=data
        outputValid=true
        displayed=target
        var middle=false
        if(moving && c.interpolate && model!=null && !unavailable && playing && speed<=1.05f){
            if(!pairValid || interval !in 27..88){model?.reset();pairValid=false}
            if(interval>=27 || interval<=0){
                middle=interpolate(clock,input) && pairValid
                pairValid=true
            }
        }
        display(middle)
        if(moving){
            boosting=middle
            if(middle){
                val saved=serial
                postDelayed({if(!closed && serial==saved)requestRender()},(interval/2).coerceIn(10L,30L))
            }
        }
    }
}
