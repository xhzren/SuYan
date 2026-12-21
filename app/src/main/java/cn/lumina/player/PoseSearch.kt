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

    fun reset(){tile=null;last=null;seen=-1000L;lastLocal=-1000L}
    fun active(time:Long):Boolean {
        if(time-seen>1450 || time<seen)reset()
        if(time-seen>270)tile=null
        return tile!=null
    }
    private fun distance(p:FloatArray,w:Int,h:Int,i:Int=234,j:Int=454)=
        hypot((p[i*2]-p[j*2])*w,(p[i*2+1]-p[j*2+1])*h)

    fun direction(p:FloatArray,w:Int,h:Int):Int {
        val x=(p[526]-p[66])*w;val y=(p[527]-p[67])*h
        return if(abs(y)<=abs(x)*1.16f){if(x<0)2 else 0} else if(y>0)1 else -1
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
            if(tile.turn==2){
                if(p[526]>=p[66])return@mapNotNull null
            }else if(tile.turn!=0){
                // Hysteresis for a head between two quarter-turns.
                val along=(p[527]-p[67])*h*tile.turn
                if(along<.86f*abs(p[526]-p[66])*w)return@mapNotNull null
            }
            p
        }.sortedByDescending{distance(it,w,h)}.take(1)
    }
    private fun lock(t:Tile,pts:Long,faces:List<FloatArray>):List<FloatArray>{
        tile=t;seen=pts;last=faces.first()
        return faces
    }
    fun probe(w:Int,h:Int,pts:Long,step:Int,scan:(Tile?)->List<FloatArray>):List<FloatArray>{
        // A head rolling past 90 degrees may vanish from both upright
        // searches. Keep only a *search hint* beyond the 270 ms lock.
        // Never output the old points or infer a match from the location.
        val prior=last
        if(prior!=null && pts-seen in 271L..1450L && prior[526]<prior[66]){
            val n=min(w,h)
            val cx=(prior[468]+prior[908])*w*.5f
            val cy=(prior[469]+prior[909])*h*.5f
            val rolled=Tile((cx.roundToInt()-n/2).coerceIn(0,w-n),
                (cy.roundToInt()-n/2).coerceIn(0,h-n),n,2)
            val height=distance(prior,w,h,10,152)
            val nearby=inspect(rolled,w,h,scan).filter{
                hypot((it[8]-prior[8])*w,(it[9]-prior[9])*h)<.65f*height &&
                    distance(it,w,h,10,152)/height in .70f..1.35f
            }
            if(nearby.isNotEmpty())return lock(rolled,pts,nearby)
        }
        val turn=when(step){
            1 -> if(w>=h)1 else 0
            2 -> if(w>=h)0 else 1
            3,5,6 -> -1
            else -> 1
        }
        val t=square(w,h,turn,null,true)
        val area=when{
            step>=5 && w>h -> Tile(((if(step==5).25f else .75f)*w-h/2).roundToInt().coerceIn(0,w-h),0,h,turn)
            step==4 && w>h -> t.copy(left=w-t.side)
            else -> t
        }
        val hit=inspect(area,w,h,scan).firstOrNull()?:return emptyList()
        // Reflections at the top/bottom of a wide frame can produce a small
        // false face far from either edge. Verify it once on real pixels.
        val side=min(w,h)
        val width=distance(hit,w,h)
        if(area.mirror && area.side>side && width<side*.37f && turn==0){
            val x=hit[8]*w;val y=hit[9]*h
            if(minOf(x,y,w-x,h-y)>.6f*width){
                val real=Tile((x.roundToInt()-side/2).coerceIn(0,w-side),
                    (y.roundToInt()-side/2).coerceIn(0,h-side),side,turn)
                val verified=inspect(real,w,h,scan).filter{
                    hypot(it[8]*w-x,it[9]*h-y)<.4f*width && distance(it,w,h)/width in .68f..1.45f
                }
                return if(verified.isEmpty())emptyList() else lock(real,pts,verified)
            }
        }
        return lock(area,pts,listOf(hit))
    }

    private fun profile(p:FloatArray,w:Int,h:Int):Boolean {
        val l=distance(p,w,h,234,4)
        val r=distance(p,w,h,454,4)
        return abs(l-r)>.63f*distance(p,w,h)
    }

    private var lastLocal=-1000L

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
            // Keep the real aspect ratio when the head is rolling. A wide
            // crop centred on the screen can miss a face in either pane.
            height>=min(w,h)*.18f && pts-lastLocal>=60 &&
                (direction(p,w,h)!=0 || abs(p[527]-p[67])*h>.28f*distance(p,w,h,33,263) ||
                    ViewPose.from(p,w,h).pitch>.48f) -> {
                lastLocal=pts
                val turn=if(p[526]<p[66] && pts-seen>=90)2 else direction(p,w,h)
                val n=if(turn==2)min(w,h) else (height*2.25f).roundToInt().coerceIn(64,min(w,h))
                val cx=(p[468]+p[908])*w*.5f
                val cy=(p[469]+p[909])*h*.5f
                Tile((cx.roundToInt()-n/2).coerceIn(0,w-n),(cy.roundToInt()-n/2).coerceIn(0,h-n),
                    n,turn)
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
        val recenter=!tile.mirror && !tile.profile
        val hit=inspect(tile,w,h,scan).filter{
            val shift=hypot(it[8]*w-x,it[9]*h-y)/height
            val ratio=distance(it,w,h,10,152)/height
            if(recenter)shift<.19f && ratio in .85f..1.16f && distance(it,w,h)/width in .84f..1.18f
            else shift<.40f && ratio in .65f..1.45f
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
