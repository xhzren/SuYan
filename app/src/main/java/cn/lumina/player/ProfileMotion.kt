package cn.lumina.player

import kotlin.math.*

// The hidden cheek and eye can move tens of pixels between two crops of
// the same profile. Use the image transform for the common movement and
// damp only the remaining change of shape, never the whole screen position.
internal object ProfileMotion {
    fun amount(p:FloatArray,w:Int,h:Int):Float {
        fun d(i:Int,j:Int)=hypot((p[2*i]-p[2*j])*w,(p[2*i+1]-p[2*j+1])*h)
        val skew=abs(d(234,4)-d(454,4))/max(1f,d(234,454))
        return ((skew-.45f)/.35f).coerceIn(0f,1f)
    }

    fun stabilize(p:FloatArray,fit:Estimate,amount:Float,dt:Long){
        if(amount<=0f || fit.error>=17f || dt>115)return
        val predicted=fit.points
        val trust=amount*amount*((17f-fit.error)/7f).coerceIn(0f,1f)*
            ((.20f-fit.travel)/.10f).coerceIn(0f,1f)
        if(trust==0f)return
        val correction=dt/(dt+88f)
        for(i in p.indices step 2){
            // Lips and eyelids can move independently of a head turn.
            val rate=when(i/2){
                0,13,14,17,78,308,145,159,374,386 -> max(.58f,correction)
                else -> correction
            }
            val k=trust*(1f-rate)
            p[i]+=(predicted[i]-p[i])*k
            p[i+1]+=(predicted[i+1]-p[i+1])*k
        }
    }
}

// Only a confirmed, textured profile can start this short optical bridge.
// Each step must still correlate with the ORIGINAL detection, not just the
// preceding patch. No extrapolation across seeks, cuts or a long pause.
internal class ProfileAnchor(val time:Long,private val p:FloatArray,private val image:Guide) {
    fun follow(t:Track,s:Sample):Track? {
        val src=t.guide?:return null
        val dst=s.guide?:return null
        val age=s.time-time
        if(age !in 1L..950L || s.time-t.seen !in 1L..110L)return null
        val w=image.w;val h=image.h
        val width=hypot((p[468]-p[908])*w,(p[469]-p[909])*h)
        if(width<10f)return null
        // During an occlusion hair and the background can look like a
        // sudden zoom. Never infer a new face size from those pixels.
        val fit=Registration.fit(t.p,src,dst,shared=true,translationOnly=true)?:return null
        val q=fit.points
        if(fit.error>15f || fit.travel>.24f || Registration.support(t.p,q,src,dst)<.80f)return null
        if(hypot((p[8]-q[8])*w,(p[9]-q[9])*h)>.53f*width)return null
        val x=q[8]*w;val y=q[9]*h
        if(min(min(x,w-x),min(y,h-y))<.27f*width)return null
        if(Registration.support(p,q,image,dst)<.65f)return null
        // Skin can remain visible when the eyes are hidden. Gradually
        // release precise warps and colour instead of painting onto hair.
        val detail=1f-((age-100)/320f).coerceIn(0f,1f)
        return t.copy(p=q,seen=s.time,guide=dst,detail=min(t.detail,detail),reliableScale=false)
    }
}
