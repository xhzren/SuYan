package cn.lumina.player

import java.util.Locale
import kotlin.math.*

internal enum class ScanDepth(val title:String,val limit:Int){
    QUICK("快筛",96), NORMAL("标准",360), FINE("精筛",720)
}

internal data class ClipPlan(val start:Long,val end:Long,val depth:ScanDepth=ScanDepth.QUICK){
    init {require(start>=0 && end>start && end<=Long.MAX_VALUE/1000)}
    val span=end-start
    // Align to the source timeline, not the current slider thumb. Adjacent
    // ranges at the same cadence can share their entire overlapping grid.
    val step:Long
        get(){
            val raw=(span+depth.limit-1)/depth.limit
            val quantum=when{
                raw<=350->return 350L
                raw<=2000->50L
                raw<=10000->250L
                raw<=60000->1000L
                else->5000L
            }
            return (raw+quantum-1)/quantum*quantum
        }
    fun times():List<Long>{
        val interval=step
        if(span<2*interval)return listOf(start+span/2)
        val mid=start/interval*interval+interval/2
        val first=if(mid>=start)mid else mid+interval
        return (first until end step interval).toList()
    }
    fun accepts(us:Long)=us>=start*1000 && us<end*1000
    fun position(tick:Int)=start+(span/100000)*tick+(span%100000)*tick/100000
    fun tick(time:Long)=((time.coerceIn(start,end)-start)*100000.0/span).roundToInt()
}

internal object ClipTime {
    fun text(ms:Long,precise:Boolean=false):String {
        val base=String.format(Locale.ROOT,"%02d:%02d:%02d",ms/3600000,ms/60000%60,ms/1000%60)
        return if(precise && ms%1000!=0L)base+String.format(Locale.ROOT,".%03d",ms%1000) else base
    }
    fun parse(input:String):Long? {
        val parts=input.trim().replace('：',':').split(':')
        if(parts.size !in 1..3)return null
        fun field(s:String):Long?=s.takeIf{it.isNotEmpty() && it.length<=10 && it.all{c->c in '0'..'9'}}?.toLongOrNull()
        val seconds=parts.last().split('.')
        val sec=field(seconds.first())?:return null
        val min=if(parts.size>1)field(parts[parts.size-2])?:return null else 0L
        val hours=if(parts.size==3)field(parts.first())?:return null else 0L
        if(seconds.size>2 || parts.size>1 && sec>=60 || parts.size==3 && min>=60)return null
        val fraction=seconds.getOrNull(1)
        val ms=if(fraction==null)0L else if(fraction.length in 1..3)
            field(fraction.padEnd(3,'0'))?:return null else return null
        return hours*3600000+min*60000+sec*1000+ms
    }
}

// Presentation time in the video track. Neither a nominal FPS nor a
// percentage is an unambiguous frame reference on variable-rate sources.
internal data class FrameOrigin(val source:String,val ptsUs:Long,val digest:String,val quality:Float){
    fun previewRange(duration:Long):ClipPlan? {
        if(duration !in 1..Long.MAX_VALUE/1000 || ptsUs>=duration*1000)return null
        val start=max(0L,ptsUs/1000-1500)
        return ClipPlan(start,min(duration,ptsUs/1000+1500))
    }
    init {
        require(source.length==64 && digest.length==64 && ptsUs>=0 && quality in 0f..1f)
    }
}

internal class SavedFrames(photos:List<ReferenceFace>,source:String){
    private val local=photos.filter{it.origin?.source==source}
    private val stamps=local.mapNotNull{it.origin?.ptsUs}.toHashSet()
    private val digests=photos.mapNotNull{it.origin?.digest}.toHashSet()
    fun saved(ptsUs:Long)=ptsUs in stamps
    fun savedImage(hash:String)=hash in digests
    fun redundant(ref:ReferenceFace):Boolean {
        val origin=ref.origin?:return false
        if(saved(origin))return true
        return local.any{known->
            known.view==ref.view && abs(known.origin!!.ptsUs-origin.ptsUs)<=8000000L &&
                cosine(known.vector,ref.vector)>=.72f
        }
    }
    fun saved(origin:FrameOrigin)=saved(origin.ptsUs) || savedImage(origin.digest)
}

internal fun adjacentTimes(times:List<Long>,center:Long):List<Long>{
    val i=times.indexOf(center)
    if(i<0 || times.size<2)return emptyList()
    val start=(i-1).coerceIn(0,max(0,times.size-3))
    return times.drop(start).take(3).takeIf{group->
        group.zipWithNext().all{(a,b)->b-a in 1..125_000L}
    }.orEmpty()
}
