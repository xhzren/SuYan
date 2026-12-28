package cn.lumina.player

import java.util.Locale
import kotlin.math.*

// A null selection means full movie, including the source's existing A/V offsets.
// UI times are milliseconds relative to the start of the video track.
internal data class ExportRange(val start:Long,val end:Long) {
    init {require(start>=0 && end>start && end<=Long.MAX_VALUE/1000)}
    val length get()=end-start
    fun preview()=ExportRange(start,min(end,start+5000))
    fun absolute(firstUs:Long)=MediaInterval(Math.addExact(firstUs,start*1000),Math.addExact(firstUs,end*1000))

    companion object {
        fun parse(left:String,right:String,duration:Long):ExportRange? {
            val a=ClipTime.parse(left)?:return null
            val b=ClipTime.parse(right)?:return null
            if(a>=b || b>duration || b>Long.MAX_VALUE/1000)return null
            return ExportRange(a,b)
        }
        fun around(position:Long,duration:Long,span:Long):ExportRange {
            require(duration in 1..Long.MAX_VALUE/1000 && span>0)
            val width=min(span,duration)
            val from=(position.coerceIn(0,duration)-width/2).coerceIn(0,duration-width)
            return ExportRange(from,from+width)
        }
    }
}

internal data class MediaInterval(val fromUs:Long,val untilUs:Long){
    val durationUs=untilUs-fromUs
    fun accepts(ptsUs:Long)=ptsUs>=fromUs && ptsUs<untilUs
    // PCM buffer indices are whole samples, rounded up at both boundaries.
    fun pcmIndex(boundaryUs:Long,bufferUs:Long,rate:Int,count:Int):Int {
        val delta=(boundaryUs-bufferUs).coerceIn(0L,(count*1000000L+rate-1)/rate)
        return min(count.toLong(),(delta*rate+999999)/1000000).toInt()
    }
}

internal enum class ExportSize(val label:String,val limit:Int){
    HD("720p",720), FULL("1080p",1080), SOURCE("最高 4K",2160)
}
internal enum class ExportQuality(val label:String,val bits:Double){
    STANDARD("标准",.115), HIGH("高画质",.19), BEST("极致",.29)
}
internal enum class ExportCodec(val label:String,val mime:String){
    AVC("H.264","video/avc"), HEVC("H.265","video/hevc")
}

internal data class ExportOptions(val range:ExportRange?=null,val size:ExportSize=ExportSize.FULL,
                                  val quality:ExportQuality=ExportQuality.HIGH,val codec:ExportCodec=ExportCodec.AVC) {
    fun bitrate(w:Int,h:Int,rate:Int):Int {
        val factor=if(codec==ExportCodec.HEVC).70 else 1.0
        return (w.toDouble()*h*rate.coerceIn(1,120)*quality.bits*factor).roundToInt().coerceIn(500000,120000000)
    }
    fun estimatedBytes(videoBps:Int,durationMs:Long,audioBps:Int):Long =
        ((videoBps.toDouble()+audioBps.coerceAtLeast(0))*durationMs.coerceAtLeast(0)/8000).toLong()
}

internal fun fileAmount(bytes:Long):String=if(bytes>=1000000000L)
    String.format(Locale.ROOT,"%.2f GB",bytes/1e9)
else String.format(Locale.ROOT,"%.1f MB",bytes/1e6)

internal data class ExportStats(val size:VideoSizePx,val bps:Int,val frames:Int,val elapsedMs:Long,
                               val positionUs:Long,val durationUs:Long){
    val percent get()=if(durationUs<=0)-1 else (100.0*positionUs/durationUs).toInt().coerceIn(0,99)
    val remainingMs get()=if(positionUs<=0 || durationUs<=0 || frames<3)null
        else (elapsedMs.toDouble()*(durationUs-positionUs).coerceAtLeast(0)/positionUs).toLong()
    fun speed()=String.format(Locale.ROOT,"%.1f 帧/秒",frames*1000.0/max(1L,elapsedMs))
    fun format()="${size.w} × ${size.h}  ·  "+String.format(Locale.ROOT,"%.1f Mbps",bps/1e6)
}
