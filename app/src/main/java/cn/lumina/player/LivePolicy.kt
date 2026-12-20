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

internal fun layerOpacity(systemLimit:Float):Float =
    if(systemLimit.isFinite())(systemLimit-.02f).coerceIn(0f,.78f) else 0f

// Aim for 60 Hz under load that leaves room for the compositor. Fall back to
// 30 without changing crop, resolution or the detector's timeline mid-stream.
internal class LivePace {
    @Volatile var interval=16
        private set
    private var slow=0
    private var fast=0
    fun measured(ms:Long){
        if(ms>18){slow++;fast=0}
        else {slow=max(0,slow-1);fast=if(ms<=12)fast+1 else 0}
        if(slow>=5){interval=33;slow=0}
        if(fast>=90){interval=16;fast=0}
    }
}

// Use local temporal evidence rather than interpreting every portrait on
// a profile page as video. This is a playback heuristic, not a media-session API.
internal class LiveMotion {
    private var previous:Guide?=null
    private var lastChange=-1000L
    private var lastSeen=-1000L
    private var activeUntil=-1L
    private var changes=0
    fun reset(){
        previous=null;lastChange=-1000;lastSeen=-1000;activeUntil=-1;changes=0
    }
    fun moving(g:Guide,box:Box,now:Long):Boolean {
        val old=previous
        if(old===g)return now<activeUntil
        previous=g
        if(old==null || old.w!=g.w || old.h!=g.h || now-lastSeen>600){
            lastSeen=now;changes=0;activeUntil=-1
            return false
        }
        lastSeen=now
        var changed=0;var total=0
        for(y in box.y.coerceAtLeast(0) until min(box.bottom,g.h)){
            for(x in box.x.coerceAtLeast(0) until min(box.right,g.w)){
                val delta=abs(g.at(x,y)-old.at(x,y))
                if(delta>=5)changed++
                total+=min(60,delta)
            }
        }
        val area=max(1,box.w*box.h)
        if(total>area*34){
            changes=0;activeUntil=-1
            return false
        }
        if(changed>=max(4,area/40)){
            changes=if(now-lastChange<300)changes+1 else 1
            lastChange=now
            if(changes>=2)activeUntil=now+850
        }
        return now<activeUntil
    }
}

// Conservative rotated bounds of the FINAL_FRAG portrait domain, q.x within
// ±.83 and q.y in [-.82,1.62]. Coordinates refer to the source GL texture.
internal fun faceBounds(pose:FloatArray,n:Int,w:Int,h:Int):Box? {
    var x0=w;var y0=h;var x1=0;var y1=0
    for(i in 0 until n){
        val k=16*i
        val u=pose[k+2];val v=pose[k+3]
        val a=pose[k+4];val b=pose[k+5]
        val x=pose[k]-.4f*b*v;val y=pose[k+1]+.4f*b*u
        val dx=.83f*a*abs(u)+1.22f*b*abs(v)+2f
        val dy=.83f*a*abs(v)+1.22f*b*abs(u)+2f
        x0=min(x0,floor(x-dx).toInt());y0=min(y0,floor(y-dy).toInt())
        x1=max(x1,ceil(x+dx).toInt());y1=max(y1,ceil(y+dy).toInt())
    }
    x0=max(0,x0);y0=max(0,y0);x1=min(w,x1);y1=min(h,y1)
    return if(x1>x0 && y1>y0)Box(x0,y0,x1-x0,y1-y0) else null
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
