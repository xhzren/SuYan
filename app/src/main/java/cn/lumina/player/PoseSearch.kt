package cn.lumina.player

import kotlin.math.*

// Keep a stable upright detector view for a sideways subject. Coordinates
// returned to tracking are always in the original, non-reflected image.
internal class PoseSearch {
    private var tile:Tile?=null
    private var seen=-1000L
    private var last:FloatArray?=null
    fun remember(pts:Long,faces:List<FloatArray>){
        if(faces.size>1)reset()
        if(faces.size==1){last=faces.first();seen=pts}
    }

    fun reset(){tile=null;last=null;seen=-1000L}
    fun active(time:Long):Boolean {
        if(time-seen>270 || time<seen)reset()
        return tile!=null
    }
    private fun distance(p:FloatArray,w:Int,h:Int,i:Int=234,j:Int=454)=
        hypot((p[i*2]-p[j*2])*w,(p[i*2+1]-p[j*2+1])*h)

    fun direction(p:FloatArray,w:Int,h:Int):Int {
        val x=(p[526]-p[66])*w;val y=(p[527]-p[67])*h
        return if(abs(y)<=abs(x)*1.16f)0 else if(y>0)1 else -1
    }
    private fun square(w:Int,h:Int,turn:Int,p:FloatArray?,mirror:Boolean):Tile {
        val short=min(w,h)
        val long=max(w,h)
        val side=if(p==null || distance(p,w,h)>.41f*short)
            min(long,(short*1.56f).roundToInt())
        else max((long*.40f).roundToInt(),(distance(p,w,h)*2.8f).roundToInt()).coerceAtMost(short)
        fun offset(n:Int,c:Float):Int=if(side>=n)(n-side)/2
            else ((c*n).roundToInt()-side/2).coerceIn(0,n-side)
        return Tile(offset(w,p?.get(8)?:.5f),offset(h,p?.get(9)?:.5f),side,turn,mirror)
    }
    private fun inspect(tile:Tile,w:Int,h:Int,scan:(Tile?)->List<FloatArray>):List<FloatArray> {
        return scan(tile).mapNotNull {a->
            if(a.size<936 || a.size%2!=0 || a.any{!it.isFinite()})return@mapNotNull null
            val p=tile.project(a,w,h)
            val size=distance(p,w,h)
            val ratio=distance(p,w,h,10,152)/size
            if(size<10f || distance(p,w,h,33,263)/size !in .23f..1.14f ||
                ratio !in .69f..(if(tile.profile)3.85f else 2.75f))return@mapNotNull null
            if(tile.profile && (ratio<1.55f || !profile(p,w,h)))return@mapNotNull null
            // Reject reflections with no visible eye or mouth. The nose
            // itself can sit just outside the original frame.
            fun inside(i:Int)=p[i*2] in 0f..1f && p[i*2+1] in 0f..1f
            val pad=if(tile.mirror)size*.14f else size*.04f
            if(p[8]*w !in -pad..w+pad || p[9]*h !in -pad..h+pad ||
                !(inside(33)||inside(263)) || !(inside(61)||inside(291)))return@mapNotNull null
            if(tile.turn!=0 && direction(p,w,h)!=tile.turn)return@mapNotNull null
            p
        }.sortedByDescending{distance(it,w,h)}.take(1)
    }
    private fun lock(t:Tile,pts:Long,faces:List<FloatArray>):List<FloatArray>{
        tile=t;seen=pts;last=faces.first()
        return faces
    }
    fun probe(w:Int,h:Int,pts:Long,step:Int,scan:(Tile?)->List<FloatArray>):List<FloatArray>{
        val turn=when(step){
            1 -> if(w>=h)1 else 0
            2 -> if(w>=h)0 else 1
            3 -> -1
            else -> 1
        }
        val t=square(w,h,turn,null,true)
        val area=if(step==4 && w>h)t.copy(left=w-t.side) else t
        val hit=inspect(area,w,h,scan)
        return if(hit.isEmpty())emptyList() else lock(area,pts,hit)
    }

    private fun profile(p:FloatArray,w:Int,h:Int):Boolean {
        val l=distance(p,w,h,234,4)
        val r=distance(p,w,h,454,4)
        return abs(l-r)>.63f*distance(p,w,h)
    }

    // Retry only after a real subject has turned or crossed a crop edge.
    // A frontal scan remains the first choice when a face returns in full.
    fun retry(w:Int,h:Int,pts:Long,scan:(Tile?)->List<FloatArray>):List<FloatArray>{
        val p=last?:return emptyList()
        if(pts-seen !in 0L..230L || tile!=null)return emptyList()
        val width=distance(p,w,h)
        val height=distance(p,w,h,10,152)
        val x=p[8]*w;val y=p[9]*h
        val tile=when{
            min(min(x,w-x),min(y,h-y))<width*.48f -> {
                val box=square(w,h,direction(p,w,h),null,true)
                val pad=(width*.28f).roundToInt().coerceAtMost(box.side/3)
                fun start(pos:Float,n:Int,default:Int)=when{
                    box.side>n -> default
                    pos<width*.48f -> -pad
                    pos>n-width*.48f -> n-box.side+pad
                    else -> (pos.toInt()-box.side/2).coerceIn(0,n-box.side)
                }
                box.copy(left=start(x,w,box.left),top=start(y,h,box.top))
            }
            direction(p,w,h)==0 && profile(p,w,h) -> {
                val n=(height*2).roundToInt().coerceIn(64,min(w,h))/4*4
                // In a profile the far cheek is extrapolated past the
                // visible features. Keep the nose within the central strip.
                val cx=.72f*x+.28f*(p[468]+p[908])*w*.5f
                Tile((cx.toInt()-n/2).coerceIn(0,w-n),(y.toInt()-n/2).coerceIn(0,h-n),n,profile=true)
            }
            else -> return emptyList()
        }
        val hit=inspect(tile,w,h,scan).filter{
            hypot(it[8]*w-x,it[9]*h-y)<height*.40f &&
                distance(it,w,h,10,152)/height in .65f..1.45f
        }
        return if(hit.isEmpty())emptyList() else lock(tile,pts,hit)
    }

    fun search(w:Int,h:Int,pts:Long,full:List<FloatArray>,scan:(Tile?)->List<FloatArray>):List<FloatArray>?{
        val wide=full.maxByOrNull{distance(it,w,h)}
        val prev=if(active(pts))last else null
        val anchor=prev?:wide?:return null
        val span=distance(anchor,w,h)
        fun gap(a:FloatArray)=hypot((anchor[8]-a[8])*w,(anchor[9]-a[9])*h)
        // Never suppress a distinct second subject on a wide rescan.
        if(full.size>1 && full.any{gap(it)>.55f*max(span,distance(it,w,h))}){
            reset();return null
        }
        val turn=tile?.turn?:direction(wide?:anchor,w,h)
        if(turn==0 && (tile==null || wide!=null)){
            tile=null
            return null
        }
        val t=tile?:square(w,h,turn,wide?:anchor,false)
        val hits=inspect(t,w,h,scan)
        if(hits.isNotEmpty()){
            val p=hits.first()
            val shift=max(abs(p[8]*w-t.left-t.side*.5f),abs(p[9]*h-t.top-t.side*.5f))
            val outside=shift>t.side*.27f
            val next=if(outside && !t.profile && !t.mirror)square(w,h,turn,p,false) else t
            return lock(next,pts,hits)
        }
        if(!t.mirror && t.side>min(w,h)){
            val edge=square(w,h,turn,null,true)
            val partial=inspect(edge,w,h,scan)
            if(partial.isNotEmpty())return lock(edge,pts,partial)
        }
        tile=null
        return null
    }
}
