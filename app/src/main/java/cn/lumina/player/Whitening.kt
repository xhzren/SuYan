package cn.lumina.player

import java.nio.ByteBuffer
import java.nio.FloatBuffer

// Keep the selection in the same snapshot as the enhancement flags. It
// follows paused redraws, trials and buffered/export jobs without becoming
// another style strength. Preferences from earlier releases select NATURAL.
internal enum class Whitening(val code:Int,val title:String){
    NATURAL(0,"自然"), COOL(1,"冷白"), PINK(2,"粉白"), LEGACY(3,"旧版");

    fun select(flags:Int)=(flags and MASK.inv()) or (code shl SHIFT)

    companion object {
        private const val SHIFT=16
        private const val MASK=3 shl SHIFT
        fun from(flags:Int)=entries.first{it.code==(flags and MASK) ushr SHIFT}
    }
}

// A single colour direction per track. Deliberately no spatial boundary,
// reference image, identity embedding or GPU readback.
internal data class Complexion(val hue:Float,val confidence:Float){
    companion object {
        val NONE=Complexion(0f,0f)

        fun measure(rgb:FloatBuffer,mask:ByteBuffer):Complexion {
            // The segmentation input is aligned RGB in [-1,1]. Sample the
            // inner portrait and downweight unreliable and desaturated areas.
            var total=0f
            var sum=0f
            var squares=0f
            for(y in 64 until 176 step 4)for(x in 76 until 180 step 4){
                val i=y*256+x
                val skin=mask.get(i).toInt() and 255
                if(skin<=153)continue
                val r=rgb.get(3*i)
                val g=rgb.get(3*i+1)
                val b=rgb.get(3*i+2)
                val span=(r-b)*.5f
                if(span<.055f || span>.50f || r>.99f || g<-.84f)continue
                val hue=(r-g)/(r-b)
                if(hue !in .25f..1.08f)continue
                val w=(skin-153)/102f*((span-.055f)/.095f).coerceIn(0f,1f)
                sum+=hue*w
                squares+=hue*hue*w
                total+=w
            }
            if(total<24f)return NONE
            val hue=sum/total
            val coherence=(1.25f-(squares/total-hue*hue)*16f).coerceIn(0f,1f)
            return Complexion(hue,coherence*((total-24)/156).coerceIn(0f,1f))
        }
    }

    // The filter advances at inference time, never on GL redraw. Trust
    // decays on weak masks instead of steering the hue toward a non-face.
    fun filtered(prior:SkinMatte?,token:Any,time:Long):Complexion {
        if(prior==null || prior.token!==token || time-prior.time !in 1L..420L)return this
        val last=prior.complexion
        val elapsed=(time-prior.time).toFloat()
        val alpha=elapsed/(elapsed+170f)
        val old=last.confidence*prior.weightAt(time)
        val nextHue=if(old<.01f)hue else last.hue+
            (hue-last.hue).coerceIn(-.14f,.14f)*alpha*confidence
        return Complexion(nextHue,old+(confidence-old)*alpha)
    }
}
