package cn.lumina.player

import kotlin.math.*

/**
 * Stabilize the shape used for one shared display frame. Never feed filtered
 * points back into registration. The current eyes anchor motion, so a moving
 * head doesn't trail behind the image while we suppress changes in face shape.
 */
internal class SharedMotion {
    private val outline=BooleanArray(468).apply{for(i in contour)this[i]=true}
    private var epoch=-1
    private var time=-1L
    private var previousTime=-1L
    private var last=emptyList<Track>()
    private var previous=emptyList<Track>()

    fun frame(id:Int,pts:Long,faces:List<Track>,w:Int,h:Int):List<Track>{
        if(id!=epoch || pts<time || pts-time>160){
            previous=emptyList()
            previousTime=-1
        }else if(time!=pts){
            previous=last
            previousTime=time
        }
        // Same-time repaints (including a late result or a style change)
        // always start at the preceding display frame, never at themselves.
        time=pts
        epoch=id
        val dt=(pts-previousTime).coerceIn(1,80).toFloat()
        last=faces.map{face->
            val old=previous.firstOrNull{it.identity===face.identity}
            if(old==null)face else smooth(old,face,w,h,dt)
        }
        return last
    }

    private fun smooth(old:Track,face:Track,w:Int,h:Int,dt:Float):Track {
        val a=old.p
        val b=face.p
        val ox=(a[66]+a[526])*.5f;val oy=(a[67]+a[527])*.5f
        val cx=(b[66]+b[526])*.5f;val cy=(b[67]+b[527])*.5f
        val ux=(a[526]-a[66])*w;val uy=(a[527]-a[67])*h
        val vx=(b[526]-b[66])*w;val vy=(b[527]-b[67])*h
        val oldSpan=hypot(ux,uy);val eyeSpan=hypot(vx,vy)
        val width=hypot((b[468]-b[908])*w,(b[469]-b[909])*h)
        val oldWidth=max(1f,hypot((a[468]-a[908])*w,(a[469]-a[909])*h))
        if(min(oldSpan,eyeSpan)<5f || width<14f || eyeSpan/oldSpan !in .45f..2.1f ||
            hypot((cx-ox)*w,(cy-oy)*h)>.33f*max(oldWidth,width))return face
        // Follow translation immediately and rotate the old shape with the
        // head. A common zoom is more reliable than a single cheek estimate.
        val turn=atan2(ux*vy-uy*vx,ux*vx+uy*vy)
        if(abs(turn)>.45f)return face
        val angle=turn*(dt/(dt+24f)+abs(turn)*4f).coerceAtMost(1f)
        val zoom=(width/oldWidth+eyeSpan/oldSpan)*.5f-1f
        val damped=zoom.coerceIn(-.1f,.1f)*dt/(dt+85f)
        // Don't leave a large stale mask over the background when the
        // camera pulls back. Require matching eye and cheek scale, and
        // avoid trusting a poor registration during a fast occlusion.
        val coherent=(1f-abs(width/oldWidth-eyeSpan/oldSpan)/.06f).coerceIn(0f,1f)
        val follow=if(min(old.strength,face.strength)>.99f && abs(face.angleGain-old.angleGain)<.15f)
            coherent*((abs(zoom)-.08f)/.08f).coerceIn(0f,1f) else 0f
        val scale=1f+damped+follow*(zoom-damped)
        val u=cos(angle)*scale;val v=sin(angle)*scale
        val points=FloatArray(b.size)
        val base=dt/(dt+100f)
        for(i in b.indices step 2){
            val x=(a[i]-ox)*w;val y=(a[i+1]-oy)*h
            val px=cx+(u*x-v*y)/w;val py=cy+(v*x+u*y)/h
            val dx=b[i]-px;val dy=b[i+1]-py
            // Eyelids and mouth must still follow expressions. Subtle,
            // independent landmark errors get much less weight.
            val delta=hypot(dx*w,dy*h)/width
            val k=when{
                delta<.00001f -> 1f
                // Limit contour correction relative to the transported
                // shape. A bad scale estimate must not collapse the jaw.
                i/2<outline.size && outline[i/2] -> min(dt/(dt+130f),.00032f*dt/delta)
                else -> (base+max(0f,delta-.006f)*13f).coerceAtMost(1f)
            }
            points[i]=b[i]-dx*(1f-k)
            points[i+1]=b[i+1]-dy*(1f-k)
        }
        // Bridge detector intervals in display time. Recover gradually after
        // an occlusion even if a full-strength result arrives all at once.
        val step=dt/1000f
        val gain=old.angleGain+((face.angleGain-old.angleGain)*dt/(dt+105f)).coerceIn(-2.1f*step,2.1f*step)
        val strength=old.strength+(face.strength-old.strength).coerceIn(-2.5f*step,3f*step)
        return face.copy(p=points,angleGain=gain,strength=strength)
    }
}
