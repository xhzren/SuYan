package cn.lumina.player

import kotlin.math.*

// A projection reports task dimensions but no screen offset. Only accept an
// edge-to-edge task, or a unique match after accounting for system insets.
internal fun taskBounds(display:Box,safe:Box,w:Int,h:Int):Box? {
    if(w<=0 || h<=0)return null
    fun axis(start:Int,end:Int,a:Int,b:Int,length:Int):Int? {
        val offsets=setOf(start,a).filter{x->x+length==end || x+length==b}
        return offsets.singleOrNull()
    }
    val x=axis(display.x,display.right,safe.x,safe.right,w)?:return null
    val y=axis(display.y,display.bottom,safe.y,safe.bottom,h)?:return null
    return Box(x,y,w,h)
}

// Count only newly latched, distinct producer timestamps. Model completion
// callbacks and forced repaints must never inflate the number shown to users.
internal class SampleRate {
    @Volatile private var last=-1L
    @Volatile private var measured=-1
    private var start=-1L
    private var frames=0
    fun reset(){last=-1;start=-1;frames=0;measured=-1}
    fun frame(now:Long){
        if(start<0 || now-last>=1000){
            reset();start=now
        }else{
            frames++
            val elapsed=now-start
            if(elapsed>=1000){
                measured=(frames*1000.0/elapsed).roundToInt()
                frames=0;start=now
            }
        }
        last=now
    }
    fun fps(now:Long):Int?=when{
        last<0->null
        now-last>=1000->0
        measured<0->null
        else->measured
    }
}
