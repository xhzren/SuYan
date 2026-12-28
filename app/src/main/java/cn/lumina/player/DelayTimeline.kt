package cn.lumina.player

internal const val MAX_DELAY=2000
// -1 preserves the adaptive one-frame timing of the HD modes.
internal val Sharing.defaultDelay get()=if(inPlace)-1 else 0
internal fun Sharing.validDelay(ms:Int)=if(ms in defaultDelay..MAX_DELAY)ms else defaultDelay

internal data class BufferBudget(val w:Int,val h:Int,val ms:Int,val budgetMiB:Int){
    init{require(w>0 && h>0 && ms in 1..MAX_DELAY)}
    val bytes=w.toLong()*h+2L*((w+1)/2)*((h+1)/2)
    val limit=minOf(64L,budgetMiB*1048576L/bytes).toInt()
    // At most one frame per time bucket, including the two partial buckets
    // at either end. Always retain the newest image of a paused producer.
    val interval=maxOf(33,(ms+maxOf(1,limit-1)-1)/maxOf(1,limit-1))
    val capacity=(ms+interval-1)/interval+1
}

internal data class CaptureStamp(val clock:Long,val time:Long,val shot:Int,val guide:Guide?)
internal data class QueuedFrame(val stamp:CaptureStamp,val slot:Int)

// Monotonic arrival time schedules presentation. Source timestamps only
// match detections and shots; they may jump or stop independently.
internal class DelayTimeline(val plan:BufferBudget){
    private val pending=ArrayDeque<QueuedFrame>()
    private var write=0
    val size get()=pending.size
    val next get()=pending.firstOrNull()?.stamp?.clock?.plus(plan.ms)
    fun take(now:Long):QueuedFrame?{
        var due:QueuedFrame?=null
        while(pending.isNotEmpty() && pending.first().stamp.clock+plan.ms<=now)due=pending.removeFirst()
        return due
    }
    fun push(stamp:CaptureStamp):Int{
        val last=pending.lastOrNull()
        if(last!=null && last.stamp.clock/plan.interval==stamp.clock/plan.interval){
            pending.removeLast()
            write=last.slot
        }
        check(pending.size<plan.capacity)
        val index=write
        pending.addLast(QueuedFrame(stamp,index))
        write=(index+1)%plan.capacity
        return index
    }
}

// One instance per projection generation. Late callbacks can finish into
// the old instance without contaminating the next task or role.
internal class DelayAnalysis {
    private val detections=ArrayDeque<Sample>()
    private val masks=ArrayDeque<SkinMatte>()
    @Synchronized fun add(sample:Sample){
        detections.addLast(sample)
        if(detections.size>80)detections.removeFirst()
    }
    @Synchronized fun add(mask:SkinMatte){
        masks.addLast(mask)
        if(masks.size>160)masks.removeFirst()
    }
    @Synchronized fun sample(shot:Int,time:Long)=detections.lastOrNull{it.epoch==shot && it.time<=time}
    @Synchronized fun skin(token:Any?,time:Long)=masks.lastOrNull{
        it.token===token && it.time<=time && it.weightAt(time)>0f
    }
}
