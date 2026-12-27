package cn.lumina.player

import java.nio.ByteBuffer
import kotlin.math.*

// Coordinates here refer to the small analysis image. Playback, the skin mask,
// guides and landmark positions always refer to the original, uncropped frame.
data class Tile(val left:Int, val top:Int, val side:Int, val turn:Int=0, val mirror:Boolean=false, val profile:Boolean=false) {
    // turn=1 straightens a clockwise-tilted head. Only the detector sees
    // these pixels. Reflection at a crop edge is a last-resort search hint.
    private fun padded(source:ByteBuffer,stride:Int,buffer:ByteBuffer):ByteBuffer {
        val height=source.limit()/(stride*4)
        fun edge(i:Int,n:Int):Int {
            if(!mirror)return i.coerceIn(0,n-1)
            val k=((i%(2*n))+2*n)%(2*n)
            return if(k<n)k else 2*n-1-k
        }
        val input=source.duplicate().order(buffer.order())
        // Expand only the central half for a narrow profile. The model can
        // then locate the visible eye, cheek and lips at its normal scale.
        val columns=IntArray(side){4*edge(left+if(profile)side/4+it/2 else it,stride)}
        for(y in 0 until side){
            val row=edge(top+y,height)*stride*4
            var out=when(turn){
                1 -> (side-1)*side+y
                -1 -> side-1-y
                2 -> (side-y)*side-1
                else -> y*side
            }
            val step=when(turn){1 -> -side; -1 -> side; 2 -> -1; else -> 1}
            for(x in 0 until side){
                buffer.putInt(out*4,input.getInt(row+columns[x]))
                out+=step
            }
        }
        buffer.limit(side*side*4)
        return buffer.slice().order(buffer.order())
    }

    fun extract(source:ByteBuffer, stride:Int, buffer:ByteBuffer):ByteBuffer {
        val row=source.duplicate()
        buffer.clear()
        if(profile || turn!=0 || left<0 || top<0 || left+side>stride || top+side>source.limit()/(stride*4))
            return padded(source,stride,buffer)
        for(y in top until top+side){
            val offset=(y*stride+left)*4
            row.limit(offset+side*4)
            row.position(offset)
            buffer.put(row)
        }
        buffer.flip()
        return buffer.slice().order(buffer.order())
    }

    fun project(points:FloatArray,w:Int,h:Int):FloatArray {
        val result=FloatArray(points.size)
        for(i in points.indices step 2){
            val u=points[i];val v=points[i+1]
            val x=if(profile).25f+.5f*u else when(turn){1 -> 1f-v; -1 -> v; 2 -> 1f-u; else -> u}
            val y=when(turn){1 -> u; -1 -> 1f-u; 2 -> 1f-v; else -> v}
            result[i]=(left+x*side)/w
            result[i+1]=(top+y*side)/h
        }
        return result
    }
}

// A fixed tile across frames avoids introducing camera motion into the model.
// Use an independent, stateless local detector: neither a tighter retry nor a
// shift of the tile should reuse landmarks in the wrong coordinate system.
class FaceSearch {
    private val profiles=ProfileSearch()
    private var disputed=false
    // Share a single YuNet result with the distant-face search. A profile
    // may request a fresh observation only after a plausible first hit.
    fun analyze(w:Int,h:Int,id:Int,pts:Long,guide:Guide,content:FloatArray,allowProfile:Boolean,
                propose:()->List<FaceHint>,scan:(Tile?)->List<FloatArray>):Sample {
        var hints:List<FaceHint>?=null
        fun once()=hints?:propose().also{hints=it}
        val faces=locate(w,h,id,pts,::once,scan)
        val pending=profiles.pending(id,pts)
        if(allowProfile && (faces.isEmpty() || (pending && !disputed && faces.size==1))){
            if(pending)once()
            val region=profiles.confirm(id,pts,guide,hints?.let{ProfileSkin.from(it,w,h,content)})
            // A single tiny crop on the fringe can take over a long profile.
            // Defer only a conflicting first observation, only while a fresh
            // five-point measurement AND the tracked texture still agree.
            val face=faces.singleOrNull()
            val conflict=face!=null && region!=null && region.strength>=.65f &&
                abs(face[8]-region.x)<.85f*region.width && abs(face[9]-region.y)<.70f*region.height &&
                (face[8]-region.x)*region.side<.10f*region.width
            disputed=conflict
            if(faces.isEmpty() || conflict)return Sample(id,pts,emptyList(),content,guide,profile=region)
        }
        disputed=false
        profiles.clear()
        return Sample(id,pts,faces,content,guide)
    }

    private val pose=PoseSearch()
    private val distant=DistantFaces()
    private var epoch=-1
    private var width=0
    private var height=0
    private var lastTime=-1L
    private var checked=-1000L
    private var probed=-1000L
    private var seen=-1000L
    // Positive entries select a region, negative ones a pose probe.
    // Return to the centre at least every third attempt after a cut.
    private val sweep=intArrayOf(0,-1,1, 0,-2,2, 0,-3,3, 0,-4,4, 0,6,7, 0,8,9)
    // On wide frames a local tile spans almost the entire short axis.
    // Prefer revisiting both sides to nearly identical top/bottom crops.
    private val wideSweep=intArrayOf(0,-1,1, 0,-2,2, 0,-3,1, 0,-5,2, 0,-6,1, 0,-4,2)
    private var index=0
    private var locked:Tile?=null
    private var prior:FloatArray?=null

    fun locate(w:Int,h:Int,id:Int,pts:Long,propose:(()->List<FaceHint>)?=null,scan:(Tile?)->List<FloatArray>):List<FloatArray> {
        val fresh=epoch!=id || width!=w || height!=h
        val found=locateNormal(w,h,id,pts,propose,scan)
        if(found.isEmpty() && min(w,h)>=64){
            val retry=pose.retry(w,h,pts,scan)
            if(retry.isNotEmpty()){locked=null;prior=null;return retry}
            if(fresh && w>=h){
                val first=pose.probe(w,h,pts,1,scan)
                if(first.isEmpty())index=2
                return first
            }
        }
        pose.remember(pts,found)
        return found
    }

    private fun locateNormal(w:Int,h:Int,id:Int,pts:Long,propose:(()->List<FaceHint>)?,scan:(Tile?)->List<FloatArray>):List<FloatArray>{
        val reset=epoch!=id || w!=width || h!=height || pts<lastTime
        lastTime=pts
        if(reset){
            checked=-1000L;probed=-1000L;index=0;pose.reset();distant.clear()
            epoch=id;width=w;height=h
        }
        if(reset || pts-seen>270){locked=null;prior=null}
        val side=min(min(w,h),(max(w,h)*.40f).roundToInt())
        if(side<64)return scan(null)
        fun region(x:Float,y:Float,n:Int=side)=Tile(
            ((x*w).roundToInt()-n/2).coerceIn(0,w-n),
            ((y*h).roundToInt()-n/2).coerceIn(0,h-n),n)
        fun span(p:FloatArray,i:Int=234,j:Int=454)=
            hypot((p[i*2]-p[j*2])*w,(p[i*2+1]-p[j*2+1])*h)
        fun valid(p:FloatArray)=p.size>=936 && p.size%2==0 && p.all{it.isFinite()}
        fun small(p:FloatArray)=span(p)<side*.335f && span(p,10,152)<side*.50f
        fun covers(tile:Tile,p:FloatArray):Boolean {
            val margin=tile.side*.24f
            return (p[8]*w-tile.left) in margin..(tile.side-margin) &&
                   (p[9]*h-tile.top) in margin..(tile.side-margin)
        }
        fun inspect(tile:Tile,minWidth:Float=9f)=scan(tile).filter(::valid).map{tile.project(it,w,h)}
            .filter{it[8] in 0f..1f && it[9] in 0f..1f && span(it)>minWidth &&
                span(it,33,263)/span(it) in .23f..1.14f && span(it,10,152)/span(it) in .55f..2.8f}
        val old=prior
        // Periodically look for a second subject, cuts and a zoom back to a
        // close-up. On ordinary locked frames use just one local inference.
        val full=if((locked==null && !pose.active(pts) && !distant.active(pts)) || pts-checked>=450){
            checked=pts
            scan(null).filter(::valid)
        }else emptyList()
        pose.search(w,h,pts,full,scan)?.let{
            locked=null;prior=null;index=0;distant.clear()
            return it
        }
        if(full.size>1 || full.any{!small(it)}){
            locked=null;prior=null;index=0;distant.clear()
            return full
        }
        if(propose!=null && old==null && !pose.active(pts)){
            val hits=distant.find(w,h,pts,propose){inspect(it,8f)}
            if(hits.isNotEmpty()){
                locked=null;prior=null;index=0
                return hits
            }
        }
        val candidate=full.firstOrNull()
        if(candidate==null && locked==null && pts-probed<65)return emptyList()
        probed=pts
        val tile=when{
            candidate!=null && !covers(locked?:region(.5f,.5f),candidate) ->
                region(candidate[8],candidate[9])
            locked!=null -> locked!!
            candidate!=null -> region(.5f,.5f)
            else -> {
                // Starting with the centre, sweep the long and short axes
                // and corners. Avoid two inferences on every no-face frame.
                val order=if(w>2f*h)wideSweep else sweep
                val i=order[index]
                index=(index+1)%order.size
                if(i<0){
                    val hit=pose.probe(w,h,pts,-i,scan)
                    if(hit.isNotEmpty())index=0
                    return hit
                }
                val x=when(i){1,6,8->.19f;2,7,9->.81f;else->.5f}
                val y=when(i){3,6,7->.19f;4,8,9->.81f;else->.5f}
                if(w>=h)region(x,y) else region(y,x)
            }
        }
        var local=inspect(tile)
        if(old==null && candidate==null){
            // Tiny, isolated detections on a texture (e.g. windows on a
            // building) must agree with a second crop before starting a mask.
            local=local.mapNotNull { a->
                val width=span(a)
                if(width>=19f || span(a,10,152)>=23f)a else {
                    val tight=(width*3.6f).roundToInt().coerceIn(48,side)
                    inspect(region(a[8],a[9],tight)).firstOrNull{
                        hypot((it[8]-a[8])*w,(it[9]-a[9])*h)<.34f*width &&
                            span(it)/width in .72f..1.40f
                    }
                }
            }
        }
        if(local.isEmpty() && old!=null && candidate==null && checked!=pts){
            // Only accept a tight retry close to the last confirmed nose,
            // and reject implausible changes of size during an occlusion.
            val size=span(old)
            val tight=(size*2.75f).roundToInt().coerceIn(48,side)
            if(tight<side*.92f){
                local=inspect(region(old[8],old[9],tight)).filter{
                    hypot((it[8]-old[8])*w,(it[9]-old[9])*h)<.53f*size &&
                        span(it)/size in .68f..1.43f
                }.take(1)
            }
        }
        // If the crop returned only an unrelated bystander, keep the subject
        // that was actually found in the wide frame.
        val match=candidate==null || local.any {
            hypot((it[8]-candidate[8])*w,(it[9]-candidate[9])*h)<.48f*span(candidate)
        }
        val answer=if(local.isEmpty() || !match)full else local
        val p=answer.firstOrNull()
        if(p!=null){
            index=0
            if(pose.direction(p,w,h)!=0){
                pose.search(w,h,pts,answer,scan)?.let{
                    locked=null;prior=null
                    return it
                }
            }
            if(small(p)){
                prior=p;seen=pts;distant.clear()
                locked=if(covers(tile,p))tile else region(p[8],p[9])
            }else{
                locked=null;prior=null
            }
        }else if(old!=null && pts-seen>=120){
            checked=-1000L
        }
        return answer
    }
}
