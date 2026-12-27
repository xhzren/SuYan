package cn.lumina.player

import java.nio.FloatBuffer
import kotlin.math.*

internal data class VideoCandidate(val timeMs:Long,val ref:ReferenceFace,val pose:ViewPose,val quality:Float)

/** Bounded offline scan. No playback frame or identity state is reused. */
internal object VideoSelection {
    fun times(durationMs:Long):List<Long>{
        if(durationMs<=0)throw PhotoProblem("无法读取视频时长，请选择本地视频")
        return ClipPlan(0,durationMs).times()
    }

    // Evaluate the same aligned 112x112 RGB planes used by SFace. Restrict
    // sharpness to the central face so subtitles and background do not win.
    fun quality(face:PhotoFace,rgb:FloatBuffer):Float{
        val span=face.distance(33,263)
        if(span<42 || face.missed>2)return 0f
        val eye=min(face.distance(159,145)/face.distance(33,133),
            face.distance(386,374)/face.distance(362,263))
        if(eye<.15f || face.distance(13,14)>.52f*face.distance(61,291))return 0f
        fun luma(i:Int)=.299f*rgb[i]+.587f*rgb[112*112+i]+.114f*rgb[2*112*112+i]
        var total=0f;var lap=0f;var clipped=0
        for(y in 34 until 90)for(x in 21 until 91){
            val i=y*112+x
            val l=luma(i)
            total+=l
            if(l<12 || l>246)clipped++
            lap+=abs(4*l-luma(i-1)-luma(i+1)-luma(i-112)-luma(i+112)).coerceAtMost(36f)
        }
        val count=56*70f
        val light=total/count
        val sharp=lap/count
        if(light !in 40f..224f || sharp<2.1f || clipped/count>.16f)return 0f
        return .42f*min(1f,sharp/9f)+.24f*min(1f,span/135f)+.16f*min(1f,eye/.34f)+
            .18f*(1f-abs(light-132f)/132f)-.05f*face.missed
    }

    fun select(frames:List<VideoCandidate>,known:List<ReferenceFace>):List<VideoCandidate>{
        val pool=VideoPool(known)
        frames.forEach(pool::add)
        return pool.best()
    }
}

// Accumulate majority support once per pair. Provisional results use the
// same anchor and view rules as final confirmation, without cubic rescans.
internal class VideoPool(private val known:List<ReferenceFace>){
    private val valid=ArrayList<VideoCandidate>()
    private val support=ArrayList<Int>()
    private val stamps=hashSetOf<Long>()
    private val digests=hashSetOf<String>()
    private fun agrees(a:ReferenceFace,b:ReferenceFace)=cosine(a.vector,b.vector)>=.46f
    fun add(c:VideoCandidate):Boolean{
        if(c.quality<=0f || c.ref.view==ViewKind.UNKNOWN)return false
        val origin=c.ref.origin
        if(origin!=null && (!stamps.add(origin.ptsUs) || !digests.add(origin.digest)))return false
        if(known.isNotEmpty() && (!agrees(known.first(),c.ref) ||
            known.any{cosine(it.vector,c.ref.vector)>.985f}))return false
        var votes=1
        if(known.isEmpty())for(i in valid.indices){
            if(agrees(c.ref,valid[i].ref)){support[i]++;votes++}
        }
        valid.add(c);support.add(votes)
        return true
    }
    fun best():List<VideoCandidate>{
        val room=MAX_PHOTOS-known.size
        if(room<=0 || valid.isEmpty())return emptyList()
        val anchor=if(known.isEmpty()){
            val best=support.max()
            if(best*2<=valid.size)return emptyList()
            valid.indices.filter{support[it]>=best*.85f && support[it]*2>valid.size}
                .map{valid[it]}.maxBy{it.quality-.30f*max(abs(it.pose.side),abs(it.pose.pitch))}
        }else null
        val base=anchor?.ref?:known.first()
        val selected=mutableListOf<VideoCandidate>()
        if(anchor!=null)selected+=anchor
        val existing=known.map{it.view}.toSet()
        for(frame in valid.sortedWith(compareBy<VideoCandidate>{it.ref.view in existing}.thenByDescending{it.quality})){
            if(selected.size>=room)break
            if(!agrees(base,frame.ref))continue
            if(selected.any{
                it.ref.view==frame.ref.view || abs(it.timeMs-frame.timeMs)<300 ||
                    hypot(it.pose.side-frame.pose.side,it.pose.pitch-frame.pose.pitch)<.28f ||
                    cosine(it.ref.vector,frame.ref.vector)>.985f
            })continue
            selected+=frame
        }
        return selected
    }
}

// Offline video only. Search whole images to avoid isolating one person
// from a group. Always give the original orientation the first veto.
internal class VideoFaceSearch {
    private var preferred=0

    // Return the rotation that would level the eyes in source coordinates.
    private fun upright(face:PhotoFace):Int {
        val dx=face.x(263)-face.x(33)
        val dy=face.y(263)-face.y(33)
        return if(abs(dx)>=abs(dy)){
            if(dx<0)180 else 0
        }else if(dy>0)-90 else 90
    }

    fun find(w:Int,h:Int,detect:(PhotoView)->List<FloatArray>):PhotoFace {
        val attempted=mutableMapOf<Int,PhotoFace?>()
        fun scan(angle:Int):PhotoFace?{
            if(angle in attempted)return attempted[angle]
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val view=PhotoView(0,0,w,h,angle)
            val faces=detect(view)
            if(faces.size>1)throw PhotoProblem("需要单人画面")
            val face=faces.firstOrNull()?.takeIf{it.size>=3*MESH_SIZE}
                ?.let{view.project(it,w,h)}?.takeIf{it.problem(w,h)==null}
            attempted[angle]=face
            return face
        }

        val raw=scan(0)
        var candidate=raw
        if(candidate==null){
            for(angle in intArrayOf(preferred,180,-90,90)){
                candidate=scan(angle)
                if(candidate!=null)break
            }
        }
        val hit=candidate?:throw PhotoProblem("未检测到人脸")
        var turn=upright(hit)
        if(raw!=null && turn==0 && preferred==180){
            // An upside-down mouth can be mistaken for the eyes. Never
            // inherit a flip solely from a previous subject or timestamp.
            val check=scan(90)?:scan(-90)
            if(check!=null && upright(check)==180)turn=180
        }
        val aligned=if(turn==0)null else scan(turn)?.takeIf{upright(it)==turn}
        val result=aligned?:hit
        preferred=upright(result)
        return result
    }
}
