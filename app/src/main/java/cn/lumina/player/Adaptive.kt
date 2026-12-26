package cn.lumina.player

import kotlin.math.*

// Append-only preference bits, also shared with the offline renderer.
internal enum class Enhancement(val title:String){
    BANDS("分频磨皮"), LIGHT("立体补光"), TONE("肤色适配"), DETAIL("五官精修"),
    FIT("脸型适配"), MEMORY("动态模板"), GUARD("防过度"), UPSCALE("AI 超分"),
    SKIN("AI 分割"), CLEAN("祛瑕疵");
    val bit get()=1 shl ordinal
    fun enabled(flags:Int)=flags and bit!=0
    companion object { const val DEFAULT=895 }
}

// Dimensionless statistics, not biometric identifiers. Use corner widths
// instead of eyelid height so a blink cannot change the template.
internal data class Proportions(val width:Float,val jaw:Float,val eyes:Float,val nose:Float) {
    companion object {
        fun from(d:(Int,Int)->Float):Proportions? {
            val width=d(234,454)
            val height=d(10,152)
            val jaw=d(172,397)/width
            val eyes=(d(33,133)+d(362,263))/(2*width)
            val nose=d(98,327)/width
            val aspect=width/height
            if(aspect !in .49f..1.16f || jaw !in .40f..1.15f ||
                eyes !in .085f.. .355f || nose !in .09f.. .41f)return null
            return Proportions(aspect,jaw,eyes,nose)
        }
        fun photo(xyz:FloatArray)=from{i,j->
            val x=xyz[3*i]-xyz[3*j];val y=xyz[3*i+1]-xyz[3*j+1]
            hypot(x,y)
        }
    }
    fun toward(other:Proportions,k:Float):Proportions {
        fun step(a:Float,b:Float,limit:Float)=a+k*(b-a).coerceIn(-limit,limit)
        return Proportions(step(width,other.width,.08f),step(jaw,other.jaw,.06f),
            step(eyes,other.eyes,.025f),step(nose,other.nose,.03f))
    }
    fun gains(fit:Boolean,guard:Boolean):FloatArray {
        fun gain(deviation:Float):Float {
            val adjust=if(fit)deviation.coerceIn(-.18f,.17f) else 0f
            val limit=if(guard)(-deviation-.09f).coerceIn(0f,.27f) else 0f
            return 1f+adjust-limit
        }
        return floatArrayOf(gain((width-.765f)*1.55f),gain((jaw-.785f)*1.65f),
            gain((.205f-eyes)*4.4f),gain((nose-.232f)*3.3f))
    }
}

internal data class FaceTemplate(val shape:Proportions?,val pose:ViewPose,val time:Long){
    companion object {
        fun observe(a:FloatArray,w:Int,h:Int,time:Long,old:FaceTemplate?,rect:FloatArray):FaceTemplate {
            fun d(i:Int,j:Int)=hypot((a[2*i]-a[2*j])*w,(a[2*i+1]-a[2*j+1])*h)
            val view=ViewPose.from(a,w,h)
            val prev=old?.takeIf{time-it.time in 0..250}
            if(prev?.time==time)return prev
            val dt=(time-(prev?.time?:time)).toFloat()
            val clipped=contour.any{a[2*it] !in rect[0]..rect[2] || a[2*it+1] !in rect[1]..rect[3]}
            val confidence=(1f-max(abs(view.side),abs(view.pitch)*.80f)).coerceIn(0f,1f)
            val good=!clipped && confidence>.43f && d(33,263)>=26 && d(13,14)<.36f*d(61,291)
            val current=if(good)Proportions.from(::d) else null
            val before=prev?.shape
            val shape=when{
                current==null->before
                before==null->current
                else->before.toward(current,confidence*dt/(dt+360f))
            }
            val k=dt/(dt+68f)
            val pose=if(prev==null)view else ViewPose(prev.pose.side+k*(view.side-prev.pose.side),
                prev.pose.pitch+k*(view.pitch-prev.pose.pitch))
            return FaceTemplate(shape,pose,time)
        }
    }
}
