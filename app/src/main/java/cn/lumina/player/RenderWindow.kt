package cn.lumina.player

import kotlin.math.*

internal const val LOCAL_BUFFER="local-render-seconds"
internal const val MAX_BUFFER_SECONDS=10
internal fun bufferSeconds(value:Int)=value.takeIf{it in 0..MAX_BUFFER_SECONDS}?:0

internal fun bufferStatus(seconds:Int,progress:Int,frames:Long):String {
    val detail=when{
        progress>=100 -> "准备播放"
        progress>0 -> "$progress%"
        frames>0 -> "已完成 ${frames} 帧"
        else -> "正在处理首帧"
    }
    return "预渲染 ${seconds} 秒 · $detail"
}

// Only completed encoder output advances this clock. Source read-ahead,
// pending inference and elapsed wall time are deliberately not counted.
internal class RenderWindow(seconds:Int){
    val targetUs=seconds*1_000_000L
    init{require(seconds in 1..MAX_BUFFER_SECONDS)}
    var waiting=true
        private set
    var aheadUs=0L
        private set
    // A decoder can need more than the 80 ms safety margin (VFR or
    // reordered frames). Refill the full target when it reports starvation.
    fun starved(){waiting=true}
    fun update(positionUs:Long,throughUs:Long?,finished:Boolean):Boolean{
        aheadUs=throughUs?.let{max(0L,it-positionUs)}?:0L
        waiting=when{
            finished -> false
            waiting -> aheadUs<targetUs
            else -> aheadUs<80_000L
        }
        return !waiting
    }
}

// Store both views in one AVC picture. One PTS and one decoder therefore
// drive original, beauty, comparison and the long-press preview.
internal fun packedLayout(width:Int,height:Int,alignW:Int,alignH:Int,
                          supported:(Int,Int)->Boolean):VideoSizePx {
    require(width>0 && height>0)
    val rows=if(width>height)2 else 1
    val cols=if(rows==1)2 else 1
    for(limit in intArrayOf(1920,1600,1440,1280,1080,960,720,540,480,360)){
        val k=min(1f,limit.toFloat()/max(width,height))
        fun aligned(n:Int,a:Int)=max(a,(n*k/a).roundToInt()*a)
        val w=aligned(width,max(2,alignW))
        val h=aligned(height,max(2,alignH))
        if((w>h)==(rows==2) && supported(w*cols,h*rows))
            return VideoSizePx(w*cols,h*rows,w,h,true)
    }
    throw ExportProblem("设备不支持此视频的缓冲尺寸")
}
