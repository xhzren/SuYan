package cn.lumina.player

import kotlin.math.*

// Display-only state. Registration always uses the latest confirmed image
// and unmodified landmarks, never this frame's stabilized contour.
internal class SharedPose {
    private var epoch=-1
    private var timestamp=-1L
    private var priorTime=-1L
    private var prior=emptyList<Track>()
    private var displayed=emptyList<Track>()

    // A single intermediate reference can span a fast turn that no longer
    // resembles the last detector frame. Never promote a relayed estimate:
    // two hops maximum, and neither changes the last confirmed timestamp.
    private data class Reference(val seen:Long,val time:Long,val p:FloatArray,val guide:Guide)
    private val references=mutableMapOf<Any,Reference>()
    private val staged=mutableMapOf<Any,Reference>()

    fun begin(id:Int,time:Long){
        if(id!=epoch || time<timestamp || time-timestamp>165){
            references.clear()
            // A sparse source (e.g. 5 fps) may still have a useful
            // contour scale. Never carry optical references across this gap.
            val sparse=id==epoch && time-timestamp in 166L..240L && displayed.size==1
            prior=if(sparse)displayed else emptyList()
            priorTime=if(sparse)timestamp else -1
        }else if(time!=timestamp){
            references.putAll(staged)
            prior=displayed
            priorTime=timestamp
        }
        staged.clear()
        epoch=id;timestamp=time
    }

    fun project(face:Track,time:Long,target:Guide?,motion:Estimate?,missing:Boolean,strength:Float):Track? {
        val src=face.guide?:return null
        if(target==null)return null
        var match=motion?:if(src===target)Estimate(face.p,0f,0f) else return null
        var support=Registration.support(face.p,match.points,src,target)
        // Save only the direct correspondence for the NEXT time step.
        // Reading from the previous step makes same-frame redraws idempotent.
        if(support>=.70f && match.error<22f && time>face.seen){
            staged[face.identity]=Reference(face.seen,time,match.points,target)
        }
        if(support<.70f || match.error>16f){
            val mid=references[face.identity]
            if(mid!=null && mid.seen==face.seen && time-mid.time in 1L..115L){
                val retry=Registration.fit(mid.p,mid.guide,target,shared=true)
                if(retry!=null && retry.error<16f){
                    val score=Registration.support(mid.p,retry.points,mid.guide,target)
                    if(score>=.72f && score>support){
                        support=score
                        match=retry
                    }
                }
            }
        }
        if(missing && time-face.seen>80){
            // A pan can leave a small matching patch of hair/background
            // after the eyes have exited. A stationary half face can stay.
            fun margin(a:FloatArray):Float{
                val x=(a[66]+a[526])*.5f;val y=(a[67]+a[527])*.5f
                return min(min(x,1f-x)*src.w,min(y,1f-y)*src.h)
            }
            val p=match.points
            val width=hypot((p[468]-p[908])*src.w,(p[469]-p[909])*src.h)
            if(margin(p)<.14f*width && margin(p)<margin(face.p)-.09f*width)return null
        }
        // A moving mouth can decorrelate the whole patch while the eyes
        // and cheeks still match. Longer gaps need direct evidence against
        // the detector frame, never a chain of relayed estimates.
        val age=time-face.seen
        val brief=age in 1L..110L
        val gap=missing && age>110 && match===motion && match.travel<.21f
        val verified=(brief && support<.72f || gap) && match.error<18f &&
            ((gap && support>.85f && match.error<11f) ||
                Registration.localEvidence(face.p,match.points,src,target))
        if(verified)support=max(support,.72f)
        if(!missing && time-face.seen in 1L..90L && (support<.62f || match.error>18f || (match.travel>.08f && support<.83f))){
            val local=Registration.recover(face.p,src,target)
            if(local!=null){
                match=Estimate(local,15f,.07f)
                support=.70f
            }
        }
        if(match.error>=25f || support<.42f || (missing && support<.56f))return null
        val confidence=min(((25f-match.error)/7f).coerceIn(0f,1f),
            ((support-.40f)/.24f).coerceIn(0f,1f))
        // Reject cuts immediately above. Dampen a single weak registration
        // between fresh detections without delaying the timeout envelope.
        val last=prior.firstOrNull{it.identity===face.identity}
        // On low-resolution faces a blink can change most of the sampled
        // pixels. A second, short projection from the same detection can
        // retain the previous level if both positions still agree. This
        // cannot revive a rejected match or extend a missed detection.
        val samePatch=last!=null && last.seen==face.seen && age in 1L..90L &&
            hypot((face.p[468]-face.p[908])*src.w,(face.p[469]-face.p[909])*src.h)<13f &&
            match.travel<.18f && hypot((last.p[8]-match.points[8])*src.w,
                (last.p[9]-match.points[9])*src.h)<1f
        val stable=if(!missing && age<=90 && last!=null &&
            ((support>=.52f && match.error<22f) || samePatch) && time-priorTime in 1L..80L)
            max(confidence,last.strength-(time-priorTime)*.002f) else confidence
        // Ease only the middle of a verified fade. Its endpoint and the
        // maximum lifetime are unchanged, including for paused redraws.
        val recent=last?.takeIf{missing && it.seen==face.seen && time-priorTime in 1L..70L}
        val hold=if(gap && verified && strength>0f){
            val fraction=(strength/face.strength).coerceIn(0f,1f)
            val lost=1f-fraction
            // With uninterrupted pixel support, 1 - (1-f)^3. Otherwise
            // leave more room to fade on sparse or uncertain observations.
            val ease=if(recent!=null)1f+lost else .66f
            strength*(1f+ease*lost)
        }else strength
        // A blink can break only the strict local quorum. For a still
        // accepted match, release the prior boost over multiple frames.
        // The original envelope caps this floor and still goes to zero.
        val level=if(recent!=null && age>110 && stable>=.90f){
            val floor=min(1.85f*strength,recent.strength-(time-priorTime)*.0085f)
            max(hold,floor)
        }else hold
        return face.copy(p=match.points,strength=level*stable,
            reliableScale=support>.91f && match.error<7f)
    }

    fun frame(faces:List<Track>,w:Int,h:Int,rect:FloatArray=floatArrayOf(0f,0f,1f,1f)):List<Track> {
        references.keys.removeAll{key->faces.none{it.identity===key}}
        staged.keys.removeAll{key->faces.none{it.identity===key}}
        val time=timestamp
        val dt=(time-priorTime).coerceIn(1,100).toFloat()
        displayed=faces.map { face ->
            if(time-priorTime>165){
                val last=prior.singleOrNull()
                val guide=face.guide
                if(faces.size==1 && last!=null && guide!=null && face.seen==time && last.seen==priorTime){
                    val p=face.p;val q=last.p
                    fun width(a:FloatArray)=hypot((a[468]-a[908])*guide.w,(a[469]-a[909])*guide.h)
                    val size=width(p)
                    if(size<13f && width(q)/size in .70f..1.42f &&
                        hypot((p[8]-q[8])*guide.w,(p[9]-q[9])*guide.h)<1.8f*size){
                        // Smooth only the outline. The new measurement owns
                        // position, identity, confidence and every feature.
                        val stable=stabilize(last,face,w,h,40f,false,sparse=true)
                        return@map face.copy(p=stable.p)
                    }
                }
                return@map face
            }
            val old=prior.firstOrNull{it.identity===face.identity}
            if(old==null)face
            else stabilize(old,face,w,h,dt,face.seen==time,clipping(face.p,w,h,rect))
        }
        return displayed
    }

    private fun stabilize(old:Track,now:Track,w:Int,h:Int,dt:Float,detected:Boolean,edge:Float=0f,sparse:Boolean=false):Track {
        val p=now.p
        fun distance(a:FloatArray,i:Int,j:Int)=hypot((a[2*i]-a[2*j])*w,(a[2*i+1]-a[2*j+1])*h)
        val eyes=distance(p,33,263)
        val width=distance(p,234,454)
        val height=distance(p,10,152)
        if(minOf(eyes,width,height)<5f)return now
        val rx=width/max(1f,distance(old.p,234,454))
        val ry=height/max(1f,distance(old.p,10,152))
        val oldEyes=max(1f,distance(old.p,33,263))
        val re=eyes/oldEyes
        val ex=(p[526]-p[66])*w/eyes
        val ey=(p[527]-p[67])*h/eyes
        val cx=(p[526]+p[66])*.5f
        val cy=(p[527]+p[67])*.5f

        // Lens zoom changes eye spacing, cheek span and vertical extent
        // together. A nod foreshortens the vertical axis, yaw the horizontal.
        val lo=minOf(rx,ry,re);val hi=maxOf(rx,ry,re)
        val common=(rx+ry+re)/3f
        val agreement=(1f-(hi-lo)/.11f).coerceIn(0f,1f)
        val guideWidth=now.guide?.let{width*it.w/w}?:width
        val resolution=((guideWidth-12f)/13f).coerceIn(0f,1f)
        val threshold=.115f-.035f*resolution
        // A projected similarity transform scales *all* spans equally,
        // even if the fit is to hair or a hand at the edge. In that case
        // agreement alone is not independent evidence of a camera zoom.
        val certainty=if(detected)1f-.45f*edge else
            (1f-edge)*((now.angleGain-.10f)/.50f).coerceIn(0f,1f)*
                ((abs(common-1f)-.04f)/.095f).coerceIn(.35f,1f)
        val zoom=if(!sparse && (detected || now.reliableScale))
            certainty*agreement*((abs(common-1f)-threshold)/.060f).coerceIn(0f,1f) else 0f
        val hidden=max(edge,ProfileMotion.amount(p,w,h))
        fun correction(r:Float):Float {
            // One hidden cheek can jump independently of the eyes. Give
            // inconsistent measurements more damping and correction room.
            val uncertain=maxOf(hidden,1f-agreement,1f-certainty)*(1f-zoom)
            val rate=.00105f-.00039f*uncertain
            val step=((r-1f)*dt/(dt+94f+66f*uncertain)).coerceIn(-rate*dt,rate*dt)
            val limit=if(sparse).29f else .22f-.10f*resolution*(1f-uncertain)+.12f*hidden
            return ((1f+step+(r-1f-step)*zoom)/r).coerceIn(1f-limit,1f+limit)
        }
        val sx=correction(rx);val sy=correction(ry)
        val a=p.copyOf()
        // Work along the current eye line, so roll and translation are
        // immediate. Never smooth the lips, pupils or eyelids into the jaw.
        val q=old.p
        val ox=(q[526]+q[66])*.5f;val oy=(q[527]+q[67])*.5f
        val ux=(q[526]-q[66])*w/oldEyes;val uy=(q[527]-q[67])*h/oldEyes
        val memory=if(sparse || oldEyes<5f)0f else
            (1f-zoom)*(34f+52f*edge)/(dt+56f+52f*edge)
        val limit=.05f*width
        for(i in contour){
            val j=2*i
            val x=(p[j]-cx)*w;val y=(p[j+1]-cy)*h
            val u=(x*ex+y*ey)*sx
            val v=(y*ex-x*ey)*sy
            // A single noisy jaw point may not change either span. Align
            // its prior by the current eye line and the corrected scales.
            val dx=(q[j]-ox)*w;val dy=(q[j+1]-oy)*h
            val du=(dx*ux+dy*uy)*rx*sx-u
            val dv=(dy*ux-dx*uy)*ry*sy-v
            val k=memory*limit/max(limit,hypot(du,dv))
            a[j]=cx+((u+k*du)*ex-(v+k*dv)*ey)/w
            a[j+1]=cy+((u+k*du)*ey+(v+k*dv)*ex)/h
        }
        val change=(now.angleGain-old.angleGain)*dt/(dt+62f)
        val gain=old.angleGain+change.coerceIn(-.0024f*dt,.0021f*dt)
        // Reacquisition must not undo a multi-frame fade in one frame.
        // This is display-only and never extends a disappearing track.
        val strength=min(now.strength,old.strength+dt*.0055f)
        return now.copy(p=a,angleGain=gain,strength=strength)
    }
}
