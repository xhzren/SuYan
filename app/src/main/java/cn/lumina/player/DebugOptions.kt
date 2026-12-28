package cn.lumina.player

import kotlin.math.*

// Stable preference bits, shared by all the playback surfaces.
internal enum class Diagnostic(val bit:Int,val title:String,val note:String,val color:Int=0) {
    CAPTURE(1,"人脸捕捉轮廓","检测帧的原始边界",0xffffc15e.toInt()),
    OUTLINE(2,"实时描边","当前画面的跟踪轮廓",0xff48f5ce.toInt()),
    FEATURES(4,"五官轮廓","眼睛、眉毛、鼻梁和嘴唇",0xffff89c2.toInt()),
    POINTS(8,"面部关键点","显示模型返回的全部关键点",0xffc4e6ff.toInt()),
    BOUNDS(16,"人脸框","跟踪范围与人脸位置",0xff9faaff.toInt()),
    AXES(32,"姿态辅助线","眼线方向与下巴中轴",0xffff805f.toInt()),
    MASK(64,"美颜蒙版","青色磨皮区域，粉色唇部",0xff54d8ff.toInt()),
    SKIN(128,"皮肤分割","绿色表示模型识别出的面部皮肤",0xff88f178.toInt()),
    EDGES(256,"画面边缘","描出脸部及周围的明暗边缘",0xffffdf93.toInt()),
    DETECTION(512,"人脸检测数据","人脸数、位置、大小、滚转角"),
    TRACKING(1024,"跟踪与表情","切镜、首次跟踪、无网格比例、恢复与表情"),
    MATCH(2048,"角色匹配与分割","匹配状态、复核分数、分割时差"),
    TIMING(4096,"帧率与耗时","输入帧率、检测用时、结果时差与渲染提交耗时")
}

internal data class DebugOptions(val bits:Int=0,val enabled:Boolean=false,val corner:Int=0) {
    val active get()=enabled && bits!=0
    fun selected(item:Diagnostic)=bits and item.bit!=0
    operator fun contains(item:Diagnostic)=active && selected(item)
    val graphics get()=active && bits and graphicsMask!=0
    val text get()=active && bits and textMask!=0
    val needsFaces get()=active && bits and Diagnostic.TIMING.bit.inv()!=0
    fun change(item:Diagnostic,checked:Boolean):DebugOptions {
        val next=if(checked)bits or item.bit else bits and item.bit.inv()
        return copy(bits=next,enabled=next!=0 && (enabled || checked))
    }
    fun master(on:Boolean)=copy(bits=if(on && bits==0)common else bits,enabled=on)
    fun encode()=bits or (if(enabled)1 shl 20 else 0) or (corner shl 21)
    companion object {
        val common=Diagnostic.OUTLINE.bit or Diagnostic.FEATURES.bit or Diagnostic.DETECTION.bit
        val all=Diagnostic.entries.fold(0){v,d->v or d.bit}
        private val graphicsMask=Diagnostic.DETECTION.bit-1
        private val textMask=all and graphicsMask.inv()
        fun decode(value:Int)=DebugOptions(value and all,value and (1 shl 20)!=0,((value ushr 21) and 7).coerceIn(0,4))
    }
}

internal data class FaceBounds(val left:Float,val top:Float,val right:Float,val bottom:Float) {
    fun size(w:Int,h:Int)= "${((right-left)*w).roundToInt()}×${((bottom-top)*h).roundToInt()}"
    companion object {
        fun from(p:FloatArray):FaceBounds {
            var l=Float.POSITIVE_INFINITY;var t=l;var r=-l;var b=r
            for(i in contour){
                val x=p[2*i];val y=p[2*i+1]
                l=min(l,x);t=min(t,y);r=max(r,x);b=max(b,y)
            }
            return FaceBounds(l,t,r,b)
        }
    }
}

internal fun rollDegrees(x:Float,y:Float)=Math.toDegrees(atan2(y,x).toDouble()).roundToInt()

internal class DebugReport(
    val sample:Sample?,val target:Long,val faces:FaceMesh,val count:Int,
    val width:Int,val height:Int,val skin:SkinMatte?,val selected:Boolean,
    val fps:Int?,val playing:Boolean,val ready:Boolean,val beauty:Boolean,val shots:ShotStats?=null,
    val submissionMs:Float?=null,val bufferInfo:String?=null
){
    fun lines(options:DebugOptions):List<String> = buildList {
        if(Diagnostic.TIMING in options){
            val rate=if(!playing)"暂停" else "${fps?.toString()?:"—"} FPS"
            add("输入  $rate   ·   渲染 $width×$height")
            bufferInfo?.let{add(it)}
            val cost=sample?.analysisMs?.takeIf{it>=0}?.toString()?:"—"
            val age=sample?.let{(target-it.time).coerceAtLeast(0).toString()}?:"—"
            add("分析 ${cost} ms   ·   时差 ${age} ms")
            submissionMs?.let{add(java.lang.String.format(java.util.Locale.ROOT,"渲染提交  %.1f ms",it))}
        }
        if(Diagnostic.DETECTION in options || Diagnostic.TRACKING in options){
            val state=when{
                !ready->"检测未就绪"
                sample==null->"等待检测"
                count>0 && !beauty->"原画"
                count>0 && faces.skinOnly->"侧脸肤质"
                count>0->"美颜"
                selected->"等待角色"
                else->"无人脸"
            }
            add("检测 ${sample?.candidateCount?:"—"}   跟踪 $count   ·   $state")
            if(Diagnostic.TRACKING in options && shots!=null){
                add(shots.line());add(shots.coverage())
            }
            for(i in 0 until count){
                val t=faces.visibleTracks[i]?:continue
                val k=i*16
                if(Diagnostic.DETECTION in options){
                    val box=FaceBounds.from(t.p)
                    val x=(box.left*width).roundToInt();val y=(box.top*height).roundToInt()
                    add("#${i+1}  ($x,$y)   ${box.size(width,height)} px")
                    val angle=rollDegrees(faces.pose[k+2],faces.pose[k+3])
                    add("${t.p.size/2} 点   ·   滚转 $angle°   ·   轨迹 ${max(0L,target-t.seen)} ms")
                }
                if(Diagnostic.TRACKING in options){
                    fun percent(n:Float)="${(n*100).roundToInt()}%"
                    val j=i*8
                    add("#${i+1}  跟踪 ${percent(t.strength)}   正脸权重 ${percent(t.angleGain)}")
                    fun eyeRatio(side:Int):String {
                        val loop=faces.eyeLoops[side]
                        val a=loop[4]*2;val b=loop[12]*2
                        val gap=hypot((t.p[a]-t.p[b])*width,(t.p[a+1]-t.p[b+1])*height)
                        return percent(gap/faces.eyes[j+4*side+2])
                    }
                    add("眼高宽比 ${eyeRatio(0)} / ${eyeRatio(1)}   唇距 ${faces.features[j+5].roundToInt()} px")
                }
            }
        }
        if(Diagnostic.MATCH in options){
            val match=sample?.match
            val status=when{
                !selected->"全部人脸"
                match==null->"等待检测"
                match.token==null->"未匹配"
                count==0->"跟踪失效"
                else->"已匹配"
            }
            val score=match?.score?.let{java.lang.String.format(java.util.Locale.ROOT,"   复核 %.3f",it)}?:""
            add("角色  $status$score")
            if(selected)add(if(skin!=null && count>0)
                "分割 ${target-skin.time} ms   权重 ${(skin.weightAt(target)*100).roundToInt()}%" else "分割  暂无有效结果")
        }
    }
}

// Work in visible pixels including letterboxing and pan. Keep the last
// corner on small ties so the panel cannot chase a moving face each frame.
internal fun clearCorner(previous:Int,screenW:Int,room:Int,w:Int,h:Int,margin:Int,gap:Int,
                         area:Crop,faces:List<FaceBounds>):Int {
    if(faces.isEmpty())return previous
    fun overlap(corner:Int):Float {
        val left=if(corner%2==0)margin else screenW-w-margin
        val top=if(corner<2)gap else room-gap-h
        var pixels=0f
        for(b in faces){
            fun x(value:Float)=area.left+(value-area.u)*area.width/area.du
            fun y(value:Float)=area.top+(value-area.v)*area.height/area.dv
            val dx=min((left+w).toFloat(),x(b.right))-max(left.toFloat(),x(b.left))
            val dy=min((top+h).toFloat(),y(b.bottom))-max(top.toFloat(),y(b.top))
            pixels+=max(0f,dx)*max(0f,dy)
        }
        return pixels
    }
    val current=overlap(previous)
    if(current==0f)return previous
    var best=previous
    var least=current
    for(i in 0..3){
        val score=overlap(i)
        if(score<least){best=i;least=score}
    }
    return if(current-least>min(w*h*.04f,current*.45f))best else previous
}
