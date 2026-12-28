package cn.lumina.player

import android.content.res.AssetManager
import android.opengl.GLES30.*

// GPU-resident full-resolution luminance, half-resolution CbCr. The
// presentation frame is unpacked into Film.previous before its slot is reused.
internal class ProjectionDelay(assets:AssetManager,private val quad:Quad,val plan:BufferBudget){
    private val timeline=DelayTimeline(plan)
    private val slots=mutableListOf<Pair<Frame,Frame>>()
    private val pack=Pass(assets,"BUFFER_PACK")
    private val unpack=Pass(assets,"BUFFER_UNPACK")
    val history=DelayAnalysis()
    val next get()=timeline.next
    private var shown:CaptureStamp?=null
    var stats=""
        private set
    private var age=0L

    private fun allocate():Pair<Frame,Frame>{
        check(slots.size<plan.limit)
        val y=Frame(plan.w,plan.h,format=GL_RED)
        try{return y to Frame((plan.w+1)/2,(plan.h+1)/2,format=GL_RG)}
        catch(e:Throwable){y.free();throw e}
    }
    fun step(now:Long,incoming:CaptureStamp?,src:Frame,dest:Frame):CaptureStamp?{
        val due=timeline.take(now)
        if(due!=null){
            val (y,uv)=slots[due.slot]
            unpack.begin(dest)
            unpack.sampler("uY",0,y.tex);unpack.sampler("uUV",1,uv.tex)
            quad.draw()
            shown=due.stamp
            age=now-due.stamp.clock
        }
        if(incoming!=null){
            val index=timeline.push(incoming)
            if(index==slots.size)slots.add(allocate())
            val (y,uv)=slots[index]
            pack.begin(y);pack.sampler("uSrc",0,src.tex)
            pack.i("uChroma",0);quad.draw()
            uv.bind();pack.i("uChroma",1);quad.draw()
        }
        if(incoming!=null || due!=null){
            val mib=(slots.size*plan.bytes+1048575)/1048576
            stats="缓冲 $age ms · ${timeline.size} 帧 · $mib MiB"
        }
        return shown
    }
    fun close(){
        for((y,uv) in slots){y.free();uv.free()}
        pack.free();unpack.free()
    }
}
