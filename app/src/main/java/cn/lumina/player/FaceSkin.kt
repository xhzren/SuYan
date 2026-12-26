package cn.lumina.player

import kotlin.math.*

// A transient per-face inbox, not an identity. Published masks are immutable.
// The renderer can still be displaying a frame older than the latest result.
class SkinSlot internal constructor(){
    @Volatile internal var results:SkinResults?=null
    internal fun at(time:Long)=results?.forFrame(this,time)
}

internal class SkinAssociation {
    private var previous:Sample?=null

    fun clear(){previous=null}

    fun assign(sample:Sample):Sample {
        val src=previous
        val image=sample.guide?:run{clear();return sample}
        val last=src?.guide
        val available=if(src!=null && last!=null && src.epoch==sample.epoch &&
            sample.time-src.time in 0..210 && image.w==last.w && image.h==last.h)
            src.faces.indices.toMutableList() else mutableListOf()
        val slots=sample.faces.map{p->
            fun distance(q:FloatArray)=hypot((p[8]-q[8])*image.w,(p[9]-q[9])*image.h)
            fun width(q:FloatArray)=hypot((q[468]-q[908])*image.w,(q[469]-q[909])*image.h)
            val span=width(p)
            val possible=available.filter{
                val prior=src!!.faces[it]
                distance(prior)<.47f*span && width(prior)/span in .70f..1.42f
            }
            // Ambiguous crossings start a new mask rather than sharing it.
            val match=possible.singleOrNull()
            if(match!=null && src!=null && last!=null &&
                Registration.support(src.faces[match],p,last,image)>.45f){
                available.remove(match)
                src.slots[match]
            }else SkinSlot()
        }
        val next=sample.copy(slots=slots)
        if(slots.isNotEmpty())previous=next
        return next
    }
}
