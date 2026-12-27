package cn.lumina.player

import java.nio.ByteBuffer
import kotlin.math.*

// Changes are measured relative to the unfiltered pixels of THIS frame.
// No comparison of absolute position or brightness across different poses.
internal data class TrialReading(
    val view:ViewKind, val video:Boolean, val similarity:Double, val detailLoss:Double,
    val clipping:Double, val lift:Double, val contourShift:Double?, val featureShift:Double?,
    val goal:Double, val delicate:Boolean
)

internal data class TrialScore(val readings:List<TrialReading>){
    val identity=readings.minOf{it.similarity}
    val loss=readings.maxOf{it.detailLoss}
    val clipping=readings.maxOf{it.clipping}
    val warp=readings.maxOf{it.contourShift?:0.0}
    val features=readings.maxOf{it.featureShift?:0.0}
    private val pairs=readings.filter{it.video}.zipWithNext()
    val jump=pairs.mapNotNull{(a,b)->
        if(a.contourShift==null || b.contourShift==null)null else abs(a.contourShift-b.contourShift)
    }.maxOrNull()
    val flicker=pairs.maxOfOrNull{(a,b)->abs(a.lift-b.lift)}
    val safe=identity>=.84 && loss<.53 && clipping<.05 && warp<.055 && features<.052 &&
        (jump?:0.0)<.032 && (flicker?:0.0)<.04
    // Equal weight per photo and per sequence. A few adjacent frames
    // shouldn't outvote all the other angles. Hard limits apply to every frame.
    fun value(plan:BeautyPlan,base:BeautyPlan):Double{
        fun cost(r:TrialReading):Double{
            val target=if(r.delicate).025 else base.levels[0]*.0021
            return 250*abs(r.lift-r.goal)+70*abs(r.detailLoss-target)+400*r.clipping+
                75*(1-r.similarity).coerceAtLeast(0.0)+180*max(0.0,(r.contourShift?:0.0)-.017)+
                165*max(0.0,(r.featureShift?:0.0)-.015)+
                (if(r.delicate) .045*plan.levels[0]+.04*plan.levels[1] else 0.0)
        }
        val samples=readings.filterNot{it.video}.map(::cost).toMutableList()
        val video=readings.filter{it.video}
        if(video.isNotEmpty())samples+=video.map(::cost).average()
        val drift=base.levels.indices.sumOf{(plan.levels[it]-base.levels[it]).toDouble().pow(2)}
        return 100-samples.average()-130*(jump?:0.0)-180*(flicker?:0.0)-.001*drift-
            120*max(0.0,.95-identity)-80*max(0.0,loss-.27)-(if(safe)0 else 35)
    }
}

internal class PlanProbe(private val raw:ByteBuffer,private val w:Int,private val h:Int,
                         private val face:PhotoFace,private val video:Boolean){
    private val span=face.distance(33,263).toDouble()
    private val pixels=mutableListOf<Int>()
    private val radius=(span*.054).roundToInt().coerceIn(2,10)
    private fun y(src:ByteBuffer,i:Int):Int{
        val k=i*4
        return ((src[k].toInt() and 255)*77+(src[k+1].toInt() and 255)*150+
            (src[k+2].toInt() and 255)*29) shr 8
    }
    init{
        for(k in intArrayOf(151,50,280,205,425)){
            val x=face.x(k).roundToInt();val row=face.y(k).roundToInt()
            for(v in row-radius..row+radius)for(u in x-radius..x+radius){
                if(u !in 1 until w-1 || v !in 1 until h-1)continue
                val i=v*w+u
                val red=raw[i*4].toInt() and 255
                val blue=raw[i*4+2].toInt() and 255
                if(y(raw,i)>35 && red-blue in -12..150)pixels+=i
            }
        }
        require(pixels.size>=32)
    }
    private class Stats(val light:Double,val texture:Double,val bright:Double)
    private fun stats(src:ByteBuffer):Stats{
        var light=0;var texture=0;var bright=0
        for(i in pixels){
            val c=y(src,i)
            light+=c
            texture+=abs(4*c-y(src,i-1)-y(src,i+1)-y(src,i-w)-y(src,i+w)).coerceAtMost(100)
            if(c>=246)bright++
        }
        val n=pixels.size.toDouble()
        return Stats(light/(255*n),texture/(4*n),bright/n)
    }
    private val original=stats(raw)
    // Match small contrast patches along the local radial direction. Ignore
    // flat regions and use an upper quartile so a single weak edge can't win.
    private fun displacement(out:ByteBuffer,indices:IntArray,center:Int):Double?{
        val d=(span*.052).roundToInt().coerceIn(2,7)
        val shifts=mutableListOf<Double>()
        for(k in indices){
            val x=face.x(k);val v=face.y(k)
            val dist=face.distance(k,center)
            val pad=d+4
            if(dist<1 || x<pad || v<pad || x>=w-pad || v>=h-pad)continue
            val i=v.roundToInt()*w+x.roundToInt()
            val dx=(x-face.x(center))/dist;val dy=(v-face.y(center))/dist
            var best=Double.POSITIVE_INFINITY;var shift=0
            val contrast=IntArray(25){j->y(raw,i+j%5-2+(j/5-2)*w)-y(raw,i)}
            if(contrast.max()-contrast.min()<14)continue
            for(t in -d..d){
                val a=i+(dx*t).roundToInt()+(dy*t).roundToInt()*w
                val c=y(out,a)
                var error=abs(t)*1.5
                for(j in contrast.indices)error+=abs(contrast[j]-y(out,a+j%5-2+(j/5-2)*w)+c)
                if(error<best){best=error;shift=t}
            }
            shifts+=abs(shift)/span
        }
        if(shifts.size<3)return null
        shifts.sort()
        return shifts[(shifts.size-1)*3/4]
    }
    fun measure(out:ByteBuffer,similarity:Double,base:BeautyPlan):TrialReading{
        val after=stats(out)
        // A smooth source can also mean low resolution or compression.
        // This precaution never labels an input as definitively retouched.
        val delicate=original.texture<1.1 || original.light>.81 || original.bright>.025
        val goal=min(base.levels[1]*.0011,max(0.0,(.76-original.light)*.23))*
            (if(delicate).45 else 1.0)
        val loss=(original.texture-after.texture)/max(1.5,original.texture)
        return TrialReading(ViewPose.from(face.p,w,h).category,video,similarity,loss,
            max(0.0,after.bright-original.bright),after.light-original.light,
            displacement(out,intArrayOf(234,93,132,172,150,176,400,379,397,361,323,454),1),
            displacement(out,intArrayOf(33,133,362,263,98,327,61,291),168),goal,delicate)
    }
}
