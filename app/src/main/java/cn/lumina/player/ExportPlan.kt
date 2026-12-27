package cn.lumina.player

import kotlin.math.*

internal enum class ExportMode(val title:String,val comparison:Comparison) {
    BEAUTY("当前美颜",Comparison.OFF), DUAL("双屏对比",Comparison.DUAL),
    AXIS("水平轴对比",Comparison.AXIS), ORIGINAL("原片",Comparison.OFF);

    companion object {
        fun current(c:Controls)=when{
            !c.on || c.amount==0 -> ORIGINAL
            c.mode==Comparison.DUAL -> DUAL
            c.mode==Comparison.AXIS -> AXIS
            else -> BEAUTY
        }
    }
}

// Freeze the role, look, total strength and divider before the first frame.
// Player zoom, long press, speed, debug overlays and interpolation are transient.
internal class ExportPlan(val mode:ExportMode,source:Controls,split:Float,
                          val flags:Int,val book:Catalog){
    val controls=source.copy(on=mode!=ExportMode.ORIGINAL,comparison=mode.comparison,
        original=false,motion=false)
    val window=VideoWindow(split=split.coerceIn(0f,1f))
    fun layout(width:Int,height:Int,rotation:Int,alignW:Int,alignH:Int,
               supported:(Int,Int)->Boolean):VideoSizePx {
        require(width>0 && height>0 && rotation in listOf(0,90,180,270))
        val w=if(rotation%180==0)width else height
        val h=if(rotation%180==0)height else width
        val dual=mode==ExportMode.DUAL
        val cols=if(dual && w<=h)2 else 1
        val rows=if(dual && w>h)2 else 1
        // Use the same processing resolution as Film. Only the presentation
        // canvas is resized to the encoder limits. Both panes stay complete.
        val scale=min(1f,1920f/max(w,h))
        val x=max(1,(w*scale).roundToInt())
        val y=max(1,(h*scale).roundToInt())
        val wide=x*cols
        val tall=y*rows
        for(limit in intArrayOf(1080,960,720,540,480,360)){
            val k=minOf(1f,limit.toFloat()/min(wide,tall),limit*16f/9/max(wide,tall))
            fun aligned(n:Int,step:Int)=max(step,(n*k/step).roundToInt()*step)
            val ow=aligned(wide,max(2,alignW))
            val oh=aligned(tall,max(2,alignH))
            if(supported(ow,oh))return VideoSizePx(ow,oh,x,y,dual)
        }
        throw ExportProblem("设备不支持该视频的导出尺寸")
    }
}

internal class ExportProblem(message:String):Exception(message)
