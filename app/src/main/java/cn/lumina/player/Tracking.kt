package cn.lumina.player

import kotlin.math.*

private fun span(p:FloatArray,w:Int,h:Int)=hypot((p[20]-p[304])*w,(p[21]-p[305])*h)
private fun dist(a:FloatArray,b:FloatArray,w:Int,h:Int)=hypot((a[8]-b[8])*w,(a[9]-b[9])*h)

internal data class Track(
    // seen is the most recent verified image time. During a partial
    // occlusion anchor.time remains the last accepted detector time.
    val p:FloatArray, val seen:Long, val guide:Guide?, val angleGain:Float, val strength:Float,
    val identity:Any=Any(), val reliableScale:Boolean=true,
    val anchor:ProfileAnchor?=null, val detail:Float=1f,
    val template:FaceTemplate?=null, val vx:Float=0f, val vy:Float=0f,
    val slot:SkinSlot?=null, val ax:Float=0f, val ay:Float=0f, val skinFloor:Float=0f
)

// This state advances only on a detector result. Repainting a paused frame,
// changing a slider or drawing an intermediate frame must not advance the filter.
internal val contour=intArrayOf(10,338,297,332,284,251,389,356,454,323,361,288,397,365,379,378,400,377,152,148,176,149,150,136,172,58,132,93,234,127,162,21,54,103,67,109)

// Signed distance to the *video* edge, including letterboxing. Move
// continuously from a complete outline to a partly extrapolated one.
internal fun clipping(p:FloatArray,w:Int,h:Int,rect:FloatArray):Float {
    var room=Float.MAX_VALUE
    for(i in contour){
        val x=p[2*i];val y=p[2*i+1]
        room=minOf(room,min(x-rect[0],rect[2]-x)*w,min(y-rect[1],rect[3]-y)*h)
    }
    val t=(.35f-room/max(1f,.16f*span(p,w,h))).coerceIn(0f,1f)
    return t*t*(3f-2f*t)
}

internal class Tracking(private val requireFace:Boolean=false) {
    private val lifetime=if(requireFace)345 else 285
    private val display=SharedPose()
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
        val cheeks=symmetry(234,454)
        val eyes=symmetry(33,263)
        val edge=clipping(a,w,h,rect)
        val tilt=abs(a[527]-a[67])*h/max(1f,d(33,263))
        // Foreshortening and offscreen cheeks both exaggerate asymmetry.
        // Moderate yaw can keep the visible cheek and eye makeup. Fade
        // strong geometric changes only as the second eye turns out of view.
        val side=((tilt-.42f)/.36f).coerceIn(0f,1f)
        val amount=side+(1f-side)*edge
        val skew=cheeks*.64f+eyes*.36f
        val curve=(1f-.68f*skew-1.32f*max(0f,skew-.46f)).coerceIn(0f,1f)
        val target=curve-edge*max(0f,curve-.86f)
        val normal=if(cheeks<=.16f)1f-cheeks*1.8f else
            (.712f-.54f*(skew-.16f).coerceAtLeast(0f)-.93f*max(0f,skew-.5f)).coerceIn(0f,1f)
        return normal+(target-normal)*amount
    }

    private fun cropped(a:FloatArray)=contour.any{
        a[2*it] !in rect[0]..rect[2] || a[2*it+1] !in rect[1]..rect[3]
    }

    // Reflection can invent a much wider far cheek. Restrict its contribution
    // using the visible forehead-to-chin axis. Keep the visible side anchored.
    private fun edgeContour(input:FloatArray,w:Int,h:Int):FloatArray{
        if(!cropped(input))return input
        val dx=(input[908]-input[468])*w;val dy=(input[909]-input[469])*h
        val width=hypot(dx,dy)
        val height=span(input,w,h)
        val excess=width-.82f*height
        if(excess<=0f || height<14)return input
        fun visible(i:Int)=input[2*i] in rect[0]..rect[2] && input[2*i+1] in rect[1]..rect[3]
        if(visible(234)==visible(454))return input
        val x=dx/width;val y=dy/width
        val sign=if(visible(234))1 else -1
        val a=input.copyOf()
        for(i in contour){
            val u=(a[2*i]-a[8])*w*x+(a[2*i+1]-a[9])*h*y
            val shift=sign*min(excess,width*.30f)*(sign*u/width+.5f).coerceIn(0f,1f)
            a[2*i]-=x*shift/w;a[2*i+1]-=y*shift/h
        }
        return a
    }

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

    private fun predict(t:Track,to:Guide?,time:Long,holdScale:Boolean=false):Estimate? {
        val from=t.guide ?: return null
        if(to==null || from===to)return null
        val dt=(time-t.seen).coerceIn(0L,105L)
        return Registration.fit(t.p,from,to,shared=requireFace,translationOnly=holdScale || t.strength<.6f,
            hintX=t.vx*dt*from.w,hintY=t.vy*dt*from.h,
            leadX=t.ax*dt*dt*.5f*from.w,leadY=t.ay*dt*dt*.5f*from.h)
    }
    private fun envelope(t:Track,now:Long):Float {
        val fade=if(requireFace)190 else 165
        val x=((now-t.seen-(lifetime-fade))/fade.toFloat()).coerceIn(0f,1f)
        return t.strength*(1-x*x*(3-2*x))
    }
    private fun advance(s:Sample,w:Int,h:Int){
        val old=current
        if(old!=null && s.epoch==old.epoch && s.time<old.time)return
        val reset=old==null || old.epoch!=s.epoch || s.time-old.time>300
        lockBorders(s.content,reset)
        val previous=if(reset)mutableListOf() else tracks.filter{it.seen<=s.time && s.time-it.seen<lifetime}.toMutableList()
        // A new epoch may start at full strength. After a genuine stretch of
        // empty frames, ramp up over several confirmations instead of flashing
        // a single full-strength warp when a face is briefly reacquired.
        val returning=!reset && old.faces.isEmpty() && previous.isEmpty()
        val next=ArrayList<Track>(2)
        // A chin or fringe may be reported as a second face in one frame.
        // Prefer the established track when two overlapping meshes compete.
        val single=previous.singleOrNull()
        val candidates=if(single!=null && s.faces.size==2 && s.faces.all{it.size>=936})
            s.faces.sortedBy{dist(single.p,it,w,h)} else s.faces
        for(input in candidates){
            if(next.size==2)break
            if(input.size<936 || input.size%2!=0 || input.any{!it.isFinite() || it !in -3f..4f})continue
            val slot=s.slots.getOrNull(s.faces.indexOf(input))
            val a=edgeContour(input,w,h)
            val size=span(a,w,h)
            val width=hypot((a[468]-a[908])*w,(a[469]-a[909])*h)
            val eyes=hypot((a[66]-a[526])*w,(a[67]-a[527])*h)
            if(size<14 || width<14 || width/size !in .18f..1.8f || eyes/width !in .12f..1.35f)continue
            if(next.any{
                val other=span(it.p,w,h)
                val limit=if(single!=null && s.match==null).44f*max(size,other) else .28f*min(size,other)
                dist(it.p,a,w,h)<limit
            })continue
            val t=previous.minByOrNull{dist(it.p,a,w,h)}
            if(t!=null && single===t && s.faces.size==1 && s.match==null &&
                t.strength>=.8f && old?.faces?.isEmpty()==true && s.time-t.seen<=240 && s.guide!=null && t.guide!=null){
                // One isolated hit can jump to the hair during a deep nod.
                // Keep the bounded gap only if the previous face is still
                // supported by this image. A cut has no such support.
                val d=dist(a,t.p,w,h)/max(size,span(t.p,w,h))
                if(d>=.32f && d<=.85f){
                    val m=predict(t,s.guide,s.time)
                    if(m!=null && m.error<15f && dist(a,m.points,w,h)>.30f*size &&
                        Registration.support(t.p,m.points,t.guide,s.guide)>.72f)continue
                }
            }
            val front=gain(a,w,h)
            // A rapid nod can move beyond the usual association radius.
            // Only link a single unambiguous face with matching pixels.
            val nearby=t!=null && single===t && s.faces.size==1 && t.guide!=null &&
                s.guide!=null && s.time-t.seen in 1L..110L &&
                dist(a,t.p,w,h) in .32f*size.. .58f*size &&
                span(t.p,w,h)/size in .82f..1.22f
            // A turning face can change its apparent landmarks faster than
            // its texture. Require the optical fit to land on the new nose.
            val projected=if(nearby)predict(t,s.guide,s.time) else null
            val fast=nearby &&
                (Registration.support(t.p,a,t.guide,s.guide)>.72f ||
                    (projected!=null && projected.error<14f &&
                     dist(a,projected.points,w,h)<.12f*size &&
                     span(projected.points,w,h)/size in .86f..1.16f &&
                     Registration.support(t.p,projected.points,t.guide,s.guide)>.45f))
            if(t==null || t.p.size!=a.size || (!fast && dist(a,t.p,w,h)>.32f*size)){
                // If this same subject already had a skin pass, carry its
                // colour through reacquisition. Keep detailed warps gradual.
                val skin=old?.profile?.takeIf{region->
                    returning && s.match==null && s.faces.size==1 && s.time-old.time<=140 &&
                        abs(a[8]-region.x)<.70f*region.width && abs(a[9]-region.y)<.50f*region.height &&
                        size/(region.height*h) in .64f..1.34f
                }
                next.add(Track(a,s.time,s.guide,front,if(returning).30f else 1f,
                    slot=slot,skinFloor=skin?.strength?:0f))
                continue
            }
            previous.remove(t)
            val fit=projected?:predict(t,s.guide,s.time)
            if(requireFace && fit!=null && fit.error>=25f){
                next.add(Track(a,s.time,s.guide,front,1f,slot=slot))
                continue
            }
            val b=fit?.points?:t.p
            val residual=max(dist(a,b,w,h),abs(size-span(b,w,h))*.65f)/size
            val side=ProfileMotion.amount(a,w,h)
            val profile=max(side,ProfileMotion.amount(t.p,w,h))
            // One implausible re-detection during a verified occlusion can
            // place the far eye in the hair. Require another observation
            // for such a change, but only if the old patch is still visible.
            if(t.anchor!=null && t.seen>t.anchor.time && old?.faces?.isEmpty()==true &&
                (residual>.07f || abs(front-t.angleGain)>.24f)){
                val supported=t.anchor.follow(t,s)
                if(supported!=null){next.add(supported);continue}
            }
            // A detection can jump even on identical pixels. Reject it only
            // when the image itself still supports the old geometry.
            if(fit!=null && fit.error<6f && residual>.082f+.10f*profile && s.time-t.seen<118){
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
            if(fit!=null && fit.error<14f && profile<.78f && (cropped(a) || cropped(t.p))){
                // A missing eye is a poor scale reference. Prefer the motion
                // of the actual pixels over a guessed second eye.
                fun eyeVisible(i:Int)=a[2*i] in rect[0]..rect[2] && a[2*i+1] in rect[1]..rect[3]
                if(eyeVisible(33) && eyeVisible(263))constrain(points,t.p,w,h)
                else if(fit.error<9f)for(i in contour)for(j in i*2..i*2+1){
                    points[j]=b[j]+(points[j]-b[j])*.26f
                }
            }
            if(fit!=null)ProfileMotion.stabilize(points,fit,profile,dt)
            val angleK=if(fit!=null && fit.error>19f)1f else
                (dt/(dt+146f)+max(0f,abs(front-t.angleGain)-.065f)*2f).coerceAtMost(1f)
            val previousTime=old?.time?:s.time
            val confidence=if(t.seen==previousTime && t.strength==1f)1f
                else min(1f,envelope(t,previousTime)+((s.time-previousTime)/130f).coerceIn(.12f,.5f))
            val anchor=if(side>0f && s.guide!=null && fit!=null && fit.error<16f && confidence==1f)
                ProfileAnchor(s.time,points,s.guide) else null
            val measured=fit!=null && fit.error<16 && s.time-t.seen<=110 && t.detail==1f
            fun velocity(k:Int,last:Float)=if(measured)
                (points[k]-t.p[k])*.76f/dt+last*.24f else 0f
            val vx=velocity(8,t.vx);val vy=velocity(9,t.vy)
            // Use acceleration only after two consecutive, consistent steps.
            // This is a second search seed, never a displacement on its own.
            val steady=measured && dt>=16 && old?.time==t.seen &&
                vx*t.vx*w*w+vy*t.vy*h*h>0f
            val ax=if(steady)(vx-t.vx)/dt else 0f
            val ay=if(steady)(vy-t.vy)/dt else 0f
            next.add(Track(points,s.time,s.guide,t.angleGain+angleK*(front-t.angleGain),confidence,t.identity,
                anchor=anchor,detail=min(1f,t.detail+dt/220f),template=t.template,
                vx=vx,vy=vy,slot=slot,ax=ax,ay=ay,
                skinFloor=if(t.seen==previousTime && dt<140)(t.skinFloor-dt*.001f).coerceAtLeast(0f) else 0f))
        }
        // A selected role produces at most one mesh. Do not composite the
        // previous location as a second face after a sudden movement.
        if(s.match!=null)previous.clear()
        // Between sparse samples a squatting or running subject can move
        // more than a face height. A weak match on the old shirt or hair
        // must not create a second face. Keep the normal multi-person hold.
        if(single!=null && s.faces.size==1 && next.size==1 && single.guide!=null &&
            span(single.p,single.guide.w,single.guide.h)<16f &&
            single.seen<s.time){
            val radius=if(s.time-single.seen>110)2.5f else 1.05f
            if(dist(single.p,next[0].p,w,h)<radius*span(single.p,w,h))previous.clear()
        }
        for(t in previous){
            if(next.size==2)break
            if(next.none{
                val limit=if(cropped(t.p) || cropped(it.p)).65f else .40f
                dist(it.p,t.p,w,h)<limit*max(span(t.p,w,h),span(it.p,w,h))
            }){
                val followed=if(s.faces.isEmpty())t.anchor?.follow(t,s) else null
                next.add(followed?:t)
            }
        }
        // Learn only from accepted measurements. Never learn from optical
        // predictions, rejected candidates or repeated display calls.
        val previousTracks=tracks
        tracks=next.map{track->
            if(track.seen!=s.time || track.detail<1f || track.strength<.8f ||
                track.anchor?.let{it.time<track.seen}==true)track
            else{
                val prior=previousTracks.find{it.identity===track.identity}
                val history=if(prior?.guide!=null && s.guide!=null &&
                    Registration.support(prior.p,track.p,prior.guide,s.guide)<.25f)null else prior?.template
                track.copy(template=FaceTemplate.observe(track.p,w,h,s.time,history,rect))
            }
        }
        current=s
    }

    fun resolve(s:Sample,pts:Long,w:Int,h:Int,target:Guide?):List<Track>{
        if(s.time>pts)return emptyList()
        if(s!==current)advance(s,w,h)
        display.begin(s.epoch,pts)
        val visible=ArrayList<Track>(2)
        fun needsVerification(t:Track)=requireFace || t.anchor!=null ||
            (t.seen<s.time && target!=null && t.guide!=null)
        for(t in tracks){
            if(pts<t.seen || pts-t.seen>=lifetime)continue
            // A nearly invisible second eye and loose hair are weak scale
            // cues. Between measurements, fit translation on the actual
            // pixels. A new detector measurement can still resize the face.
            val motion=predict(t,target,pts,holdScale=ProfileMotion.amount(t.p,w,h)>.80f)
            val f=envelope(t,pts)
            if(f<=0f)continue
            val missing=t.seen<s.time
            if(needsVerification(t)){
                if(missing || (target!=null && t.guide!==target)){
                    display.project(t,pts,target,motion,missing,f)?.let{visible.add(it)}
                }else visible.add(t)
                continue
            }
            if(motion!=null && motion.error>25f)continue
            val confidence=if(motion==null)1f else ((25f-motion.error)/10f).coerceIn(0f,1f)
            visible.add(t.copy(p=motion?.points?:t.p,strength=f*confidence))
        }
        // Check overlap again in display coordinates. A fast pan can
        // project a held track onto the one newly measured face.
        if(visible.size==2 && s.faces.size==1){
            val confirmed=visible.singleOrNull{it.seen==s.time}
            if(confirmed!=null)visible.removeAll{
                it.seen<s.time && dist(it.p,confirmed.p,w,h)<.28f*min(span(it.p,w,h),span(confirmed.p,w,h))
            }
        }
        // Do not revive a rejected optical match after a scene change.
        // A player without an image guide still uses its normal timeout.
        tracks=tracks.filter { old ->
            !needsVerification(old) || visible.any{it.identity===old.identity}
        }
        return display.frame(visible,w,h,rect)
    }
}
