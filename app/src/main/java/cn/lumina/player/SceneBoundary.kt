package cn.lumina.player

import java.nio.ByteBuffer
import kotlin.math.*

// The guide already exists for motion fitting. Sample the whole frame,
// ignoring stationary black bars. Exposure steps keep spatial correlation.
object SceneBoundary {
    @JvmStatic fun changed(old:Guide?,now:Guide):Boolean {
        if(old==null || old===now || old.w!=now.w || old.h!=now.h ||
            now.w<24 || now.h<18)return false
        var n=0;var changed=0
        var a=0f;var b=0f;var aa=0f;var bb=0f;var ab=0f
        for(row in 0 until 18)for(col in 0 until 24){
            val x=(2*col+1)*now.w/48;val y=(2*row+1)*now.h/36
            val u=old.at(x,y);val v=now.at(x,y)
            if(max(u,v)<10)continue
            n++
            if(abs(u-v)>25)changed++
            a+=u;b+=v;aa+=u*u;bb+=v*v;ab+=u*v
        }
        if(n<108 || changed<n*.46f)return false
        val va=max(0f,aa-a*a/n);val vb=max(0f,bb-b*b/n)
        val cov=ab-a*b/n
        if(va+vb-2*cov<n*28*28)return false
        return min(va,vb)<n*16 || cov<.59f*sqrt(va*vb)
    }
}

// The primary buffer is lent to the detector. Only a new shot may reserve
// the other buffer. No queued ordinary samples, no waiting on the GL thread.
internal class DetectorBuffers {
    private val slots=arrayOfNulls<ByteBuffer>(2)
    private var used=0
    @Synchronized fun acquire(size:Int,priority:Boolean):ByteBuffer? {
        val index=when {
            used==0->0
            !priority || used==3->return null
            used==1->1
            else->0
        }
        val pixels=slots[index]?.takeIf{it.capacity()==size}?:direct(size).also{slots[index]=it}
        used=used or (1 shl index)
        return pixels.apply{clear()}
    }
    @Synchronized fun release(pixels:ByteBuffer){
        val index=slots.indexOfFirst{it===pixels}
        if(index>=0)used=used and (1 shl index).inv()
    }
}

// The decoder can already be on a new shot while the display is still
// showing the last texture of the previous shot.
internal class ShotTimeline {
    var latest=0
        private set
    private var previous=0
    fun reset(){latest++;previous=latest}
    fun append(){previous=latest}
    fun cut(){latest++}
    fun forFrame(delayed:Boolean)=if(delayed)previous else latest
}

// Measure on the display clock, never on the decoder's newer texture.
// A delayed detection that arrives on a paused frame adds no video time.
internal class ShotStats {
    private var shot=-1
    private var start=0L
    var cuts=0
        private set
    var firstFace:Long?=null
        private set

    private var last=-1L
    private var gapStart=-1L
    private var frames=0L
    private var empty=0L
    var recoveryMs:Long?=null
        private set
    val emptyPercent:Float? get()=if(frames==0L)null else 100f*empty/frames

    private fun clearCoverage(){
        last=-1L;gapStart=-1L;frames=0L;empty=0L;recoveryMs=null
    }
    fun reset(){shot=-1;cuts=0;firstFace=null;clearCoverage()}
    fun record(id:Int,time:Long,visible:Boolean){
        if(shot!=id){
            if(shot!=-1)cuts++
            shot=id;start=time;firstFace=null;clearCoverage()
        }
        // Count the first presentation of each video timestamp after lock.
        // A late repaint can acquire the initial face, but never rewrite
        // a gap that viewers already saw, or advance the video clock.
        if(firstFace==null){
            if(!visible)return
            firstFace=(time-start).coerceAtLeast(0)
        }
        if(time<=last)return
        last=time;frames++
        if(!visible){
            empty++
            if(gapStart<0)gapStart=time
        }else if(gapStart>=0){
            recoveryMs=time-gapStart
            gapStart=-1
        }
    }
    fun coverage():String{
        val rate=emptyPercent?.let{java.lang.String.format(java.util.Locale.ROOT,"%.1f%%",it)}?:"—"
        val restored=if(gapStart>=0)"等待中" else recoveryMs?.let{"$it ms"}?:"—"
        return "无网格 $rate   ·   恢复 $restored"
    }
    fun line()="切镜 $cuts 次   ·   首次跟踪 ${firstFace?.let{"$it ms"}?:"—"}"
}
