package cn.lumina.player

import java.nio.ByteBuffer
import kotlin.math.*

// Coordinates here refer to the small analysis image. Playback, the skin mask,
// guides and landmark positions always refer to the original, uncropped frame.
data class Tile(val left:Int, val top:Int, val side:Int) {
    fun extract(source:ByteBuffer, stride:Int, buffer:ByteBuffer):ByteBuffer {
        val row=source.duplicate()
        buffer.clear()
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
            result[i]=(left+points[i]*side)/w
            result[i+1]=(top+points[i+1]*side)/h
        }
        return result
    }
}

// A fixed tile across frames avoids introducing camera motion into the model.
// Use an independent, stateless local detector: neither a tighter retry nor a
// shift of the tile should reuse landmarks in the wrong coordinate system.
class FaceSearch {
    private var epoch=-1
    private var width=0
    private var height=0
    private var checked=-1000L
    private var probed=-1000L
    private var seen=-1000L
    private var index=0
    private var locked:Tile?=null
    private var prior:FloatArray?=null

    fun locate(w:Int,h:Int,id:Int,pts:Long,scan:(Tile?)->List<FloatArray>):List<FloatArray> {
        val reset=epoch!=id || w!=width || h!=height || pts<max(probed,checked)
        if(reset){
            checked=-1000L;probed=-1000L;index=0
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
        fun inspect(tile:Tile)=scan(tile).filter(::valid).map{tile.project(it,w,h)}
            .filter{it[8] in 0f..1f && it[9] in 0f..1f && span(it)>9f &&
                span(it,33,263)/span(it) in .23f..1.14f && span(it,10,152)/span(it) in .55f..2.8f}
        val old=prior
        // Periodically look for a second subject, cuts and a zoom back to a
        // close-up. On ordinary locked frames use just one local inference.
        val full=if(locked==null || pts-checked>=450){
            checked=pts
            scan(null).filter(::valid)
        }else emptyList()
        if(full.size>1 || full.any{!small(it)}){
            locked=null;prior=null;index=0
            return full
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
                val i=index++ % 10
                val x=when(i){1,6,8->.19f;2,7,9->.81f;else->.5f}
                val y=when(i){3,6,7->.19f;4,8,9->.81f;else->.5f}
                if(w>=h)region(x,y) else region(y,x)
            }
        }
        var local=inspect(tile)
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
            if(small(p)){
                prior=p;seen=pts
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
