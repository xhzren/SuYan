package cn.lumina.player

import kotlin.math.*

private fun span(p:FloatArray,w:Int,h:Int)=hypot((p[20]-p[304])*w,(p[21]-p[305])*h)
private fun dist(a:FloatArray,b:FloatArray,w:Int,h:Int)=hypot((a[8]-b[8])*w,(a[9]-b[9])*h)

internal data class Track(
    val p:FloatArray, val seen:Long, val guide:Guide?, val angleGain:Float, val strength:Float,
    val identity:Any=Any()
)

// This state advances only on a detector result. Repainting a paused frame,
// changing a slider or drawing an intermediate frame must not advance the filter.
internal val contour=intArrayOf(10,338,297,332,284,251,389,356,454,323,361,288,397,365,379,378,400,377,152,148,176,149,150,136,172,58,132,93,234,127,162,21,54,103,67,109)

internal class Tracking(private val requireFace:Boolean=false) {
    private val display=if(requireFace)SharedMotion() else null
    private val lifetime=285
    private var tracks=emptyList<Track>()
    private var current:Sample?=null
    private var pendingRect:FloatArray?=null
    private var repeats=0
    var rect=floatArrayOf(0f,0f,1f,1f)
        private set

    private fun lockBorders(r:FloatArray,reset:Boolean) {
        fun near(a:FloatArray,b:FloatArray)=a.indices.all{abs(a[it]-b[it])<.006f}
        if(reset || near(r,rect)){
            if(reset)rect=r
            pendingRect=null;repeats=0
        }else{
            if(pendingRect?.let{near(it,r)}!=true){pendingRect=r;repeats=0}
            if(++repeats>=3){rect=r;pendingRect=null;repeats=0}
        }
    }
    private fun gain(a:FloatArray,w:Int,h:Int):Float {
        fun d(i:Int,j:Int)=hypot((a[2*i]-a[2*j])*w,(a[2*i+1]-a[2*j+1])*h)
        fun symmetry(i:Int,j:Int)=abs(d(i,4)-d(j,4))/max(1f,d(i,j))
        // The forehead or chin can cross a crop edge repeatedly on a
        // close-up. Blend the two yaw measurements through that boundary.
        val weight=if(requireFace){
            val edge=min(min(a[468]-rect[0],rect[2]-a[908])*w,
                min(a[21]-rect[1],rect[3]-a[305])*h)
            .68f*(.5f-edge/max(1f,d(234,454)*.14f)).coerceIn(0f,1f)
        }else if(cropped(a)).68f else 0f
        return (1f-(symmetry(234,454)*(1-weight)+symmetry(33,263)*weight)*1.8f).coerceIn(0f,1f)
    }

    private fun cropped(a:FloatArray)=a[468]<rect[0] || a[908]>rect[2] ||
        a[21]<rect[1] || a[305]>rect[3]

    // When a cheek is off screen, detector estimates for that cheek have
    // little support. Transport the old contour using the internal eye span.
    // Retain a small correction so genuine turns can still change the outline.
    private fun constrain(p:FloatArray,from:FloatArray,w:Int,h:Int){
        val ox=(from[66]+from[526])*.5f;val oy=(from[67]+from[527])*.5f
        val nx=(p[66]+p[526])*.5f;val ny=(p[67]+p[527])*.5f
        val u=(from[526]-from[66])*w;val v=(from[527]-from[67])*h
        val x=(p[526]-p[66])*w;val y=(p[527]-p[67])*h
        val den=max(1f,u*u+v*v)
        val a=(x*u+y*v)/den;val b=(y*u-x*v)/den
        if(a !in .55f..1.82f || abs(b)>.32f)return
        for(i in contour){
            val j=i*2
            val px=(from[j]-ox)*w;val py=(from[j+1]-oy)*h
            val tx=nx+(a*px-b*py)/w;val ty=ny+(b*px+a*py)/h
            p[j]=tx+.22f*(p[j]-tx);p[j+1]=ty+.22f*(p[j+1]-ty)
        }
    }

    private fun predict(t:Track,to:Guide?):Estimate? {
        val from=t.guide ?: return null
        if(to==null || from===to)return null
        return Registration.fit(t.p,from,to)
    }
    private fun envelope(t:Track,now:Long):Float {
        val x=((now-t.seen-120)/165f).coerceIn(0f,1f)
        return t.strength*(1-x*x*(3-2*x))
    }
    private fun advance(s:Sample,w:Int,h:Int){
        val old=current
        if(old!=null && s.epoch==old.epoch && s.time<old.time)return
        val reset=old==null || old.epoch!=s.epoch || s.time-old.time>300
        lockBorders(s.content,reset)
        // An explicit empty detection on a shared app may be a page change.
        // Drop its old mesh. Inference gaps still use normal frame registration.
        if(requireFace && s.faces.isEmpty()){
            tracks=emptyList()
            current=s
            return
        }
        val previous=if(reset)mutableListOf() else tracks.filter{it.seen<=s.time && s.time-it.seen<lifetime}.toMutableList()
        // A new epoch may start at full strength. After a genuine stretch of
        // empty frames, ramp up over several confirmations instead of flashing
        // a single full-strength warp when a face is briefly reacquired.
        val returning=!reset && old.faces.isEmpty() && previous.isEmpty()
        val next=ArrayList<Track>(2)
        for(a in s.faces){
            if(next.size==2)break
            if(a.size<936 || a.size%2!=0 || a.any{!it.isFinite() || it !in -3f..4f})continue
            val size=span(a,w,h)
            val width=hypot((a[468]-a[908])*w,(a[469]-a[909])*h)
            val eyes=hypot((a[66]-a[526])*w,(a[67]-a[527])*h)
            if(size<14 || width<14 || width/size !in .18f..1.8f || eyes/width !in .12f..1.35f)continue
            if(next.any{dist(it.p,a,w,h)<.28f*min(size,span(it.p,w,h))})continue
            val t=previous.minByOrNull{dist(it.p,a,w,h)}
            val front=gain(a,w,h)
            if(t==null || t.p.size!=a.size || dist(a,t.p,w,h)>.32f*size){
                val strength=when{
                    !returning -> 1f
                    requireFace -> .10f
                    else -> .30f
                }
                next.add(Track(a,s.time,s.guide,front,strength))
                continue
            }
            previous.remove(t)
            val fit=predict(t,s.guide)
            val b=fit?.points?:t.p
            val residual=max(dist(a,b,w,h),abs(size-span(b,w,h))*.65f)/size
            // A detection can jump even on identical pixels. Reject it only
            // when the image itself still supports the old geometry.
            if(fit!=null && fit.error<6f && residual>.082f && s.time-t.seen<118){
                next.add(t);continue
            }
            val dt=(s.time-t.seen).coerceIn(1,150)
            val weight=(dt/(dt+116f)+max(0f,residual-.003f)*20f).coerceIn(.12f,1f)
            val points=FloatArray(a.size)
            for(i in a.indices step 2){
                val dx=a[i]-b[i];val dy=a[i+1]-b[i+1]
                val difference=hypot(dx*w,dy*h)/size
                // A blinking eyelid or moving mouth can move independently
                // of the face. Follow real motion but damp subpixel noise.
                val local=max(weight,((difference-.005f)*32f).coerceIn(0f,1f))
                points[i]=b[i]+dx*local;points[i+1]=b[i+1]+dy*local
            }
            if(fit!=null && fit.error<14f && (cropped(a) || cropped(t.p)))constrain(points,t.p,w,h)
            val angleK=if(fit!=null && fit.error>19f)1f else
                (dt/(dt+146f)+max(0f,abs(front-t.angleGain)-.065f)*2f).coerceAtMost(1f)
            val previousTime=old?.time?:s.time
            val confidence=if(t.seen==previousTime && t.strength==1f)1f
                else min(1f,envelope(t,previousTime)+((s.time-previousTime)/130f).coerceIn(.12f,.5f))
            next.add(t.copy(p=points,seen=s.time,guide=s.guide,
                angleGain=t.angleGain+angleK*(front-t.angleGain),strength=confidence))
        }
        for(t in previous){
            if(next.size==2)break
            if(next.none{dist(it.p,t.p,w,h)<.40f*max(span(t.p,w,h),span(it.p,w,h))})next.add(t)
        }
        tracks=next
        current=s
    }

    fun resolve(s:Sample,pts:Long,w:Int,h:Int,target:Guide?,displayTime:Long=pts):List<Track>{
        if(s.time>pts)return emptyList()
        if(s!==current)advance(s,w,h)
        val visible=ArrayList<Track>(2)
        for(t in tracks){
            if(pts<t.seen || pts-t.seen>=lifetime)continue
            val motion=predict(t,target)
            if(requireFace && target!=null && t.guide!==target && motion==null)continue
            val f=envelope(t,pts)
            if(f<=0f)continue
            if(motion!=null && motion.error>25f)continue
            val confidence=if(motion==null)1f else ((25f-motion.error)/10f).coerceIn(0f,1f)
            visible.add(t.copy(p=motion?.points?:t.p,strength=f*confidence))
        }
        return display?.frame(s.epoch,displayTime,visible,w,h)?:visible
    }
}
