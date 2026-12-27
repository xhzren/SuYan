package cn.lumina.player

import ai.onnxruntime.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

// Proposals in the existing detector image. A box is never itself a track.
data class FaceHint @JvmOverloads constructor(val x:Float,val y:Float,val width:Float,val height:Float,
                                             val score:Float,val keypoints:FloatArray?=null)

class DistantDetector(model:ByteArray):AutoCloseable {
    private val env=OrtEnvironment.getEnvironment()
    private val session=OrtSession.SessionOptions().use {
        it.setIntraOpNumThreads(2);it.setInterOpNumThreads(1)
        it.addConfigEntry("session.intra_op.allow_spinning","0")
        env.createSession(model,it)
    }
    private val name=session.inputNames.single()
    private var input=direct(0).asFloatBuffer()

    fun propose(rgba:ByteBuffer,w:Int,h:Int):List<FaceHint>{
        // YuNet expects BGR float planes in the original 0..255 range.
        val cols=(w+31)/32*32;val rows=(h+31)/32*32
        val plane=cols*rows
        if(input.capacity()!=plane*3)input=direct(plane*12).asFloatBuffer()
        val pixels=rgba.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        for(y in 0 until rows)for(x in 0 until cols){
            val i=y*cols+x
            if(x>=w || y>=h){
                input.put(i,0f);input.put(i+plane,0f);input.put(i+2*plane,0f)
            }else{
                val rgb=pixels.getInt(4*(y*w+x))
                input.put(i,((rgb ushr 16) and 255).toFloat())
                input.put(plane+i,((rgb ushr 8) and 255).toFloat())
                input.put(plane*2+i,(rgb and 255).toFloat())
            }
        }
        val boxes=ArrayList<FaceHint>()
        OnnxTensor.createTensor(env,input,longArrayOf(1,3,rows.toLong(),cols.toLong())).use{tensor->
            session.run(mapOf(name to tensor)).use{result->
                for(stride in intArrayOf(8,16,32)){
                    fun field(key:String)=(result.get("${key}_$stride").get() as OnnxTensor).floatBuffer
                    val cls=field("cls");val obj=field("obj");val box=field("bbox")
                    val points=field("kps")
                    val nx=cols/stride
                    for(i in 0 until nx*(rows/stride)){
                        val product=cls[i]*obj[i]
                        if(product<.50f*.50f)continue
                        val x=(i%nx+box[i*4])*stride
                        val y=(i/nx+box[i*4+1])*stride
                        // YuNet regresses five points relative to the grid cell, not the box.
                        val kps=if(product<.70f*.70f)null else FloatArray(10){j->
                            ((if(j%2==0)i%nx else i/nx)+points[i*10+j])*stride
                        }
                        boxes.add(FaceHint(x,y,exp(box[i*4+2])*stride,exp(box[i*4+3])*stride,sqrt(product),kps))
                    }
                }
            }
        }
        return boxes
    }
    override fun close()=session.close()
}

internal class DistantFaces {
    private var checked=-1000L
    private var seen=-1000L
    private var hints=emptyList<FaceHint>()
    fun clear(){checked=-1000;seen=-1000;hints=emptyList()}
    fun active(time:Long)=hints.isNotEmpty() && time-seen in 0..240

    fun find(w:Int,h:Int,time:Long,propose:()->List<FaceHint>,scan:(Tile)->List<FloatArray>):List<FloatArray>{
        val prior=if(active(time))hints else emptyList()
        val small=min(w,h)
        fun near(a:FaceHint,b:FaceHint)=hypot(a.x-b.x,a.y-b.y)<.65f*max(a.width,b.width)
        fun accepted(p:FloatArray,q:FaceHint):Boolean{
            fun span(i:Int,j:Int)=hypot((p[2*i]-p[2*j])*w,(p[2*i+1]-p[2*j+1])*h)
            val width=span(234,454)
            val eyeY=(p[67]+p[527])*.5f
            // At roughly ten pixels a one-pixel quantization error accounts
            // for most of the variation in a tilted face's measured height.
            val tolerance=if(q.width<14f && q.score>=.80f).05f else 0f
            return width/q.width in .58f..1.47f && span(10,152)/q.height in (.59f-tolerance)..1.54f &&
                span(33,263)/width in .34f.. .94f && p[66]<p[526] && p[27]>eyeY &&
                hypot(p[8]*w-q.x,p[9]*h-q.y)<(.48f+tolerance)*q.width
        }
        var retry=true
        fun confirm(q:FaceHint):FloatArray?{
            fun crop(n:Int):FloatArray?{
                val tile=Tile((q.x.roundToInt()-n/2).coerceIn(0,w-n),(q.y.roundToInt()-n/2).coerceIn(0,h-n),n)
                return scan(tile).firstOrNull{accepted(it,q)}
            }
            val n=(3.05f*q.width).roundToInt().coerceIn(36,small)
            crop(n)?.let{return it}
            // One extra scale per frame, shared between new and locked
            // subjects. A different crop can recover a borderline mesh.
            if(!retry || q.score<.80f)return null
            retry=false
            // Give minimum-size crops more context instead of further
            // magnifying individual pixels. Larger boxes can be tightened.
            val side=if(n==36)min(48,small) else (2.60f*q.width).roundToInt().coerceIn(28,small)
            return if(side==n)null else crop(side)
        }
        val found=ArrayList<FloatArray>(2)
        val next=ArrayList<FaceHint>(2)
        fun add(q:FaceHint){
            val p=confirm(q)?:return
            val span=hypot((p[468]-p[908])*w,(p[469]-p[909])*h)
            val updated=FaceHint((p[468]+p[908])*.5f*w,(p[21]+p[305])*.5f*h,
                q.width*.7f+span*.3f,q.height*.7f+.3f*hypot((p[20]-p[304])*w,(p[21]-p[305])*h),q.score)
            if(next.none{near(it,updated)}){found.add(p);next.add(updated)}
        }
        // Keep the two crops separate. Always re-detect their meshes,
        // including on a frame between wide searches.
        if(time-seen<=110)for(q in prior)add(q)
        val missing=next.size<prior.size
        val interval=when{
            missing->65
            next.isNotEmpty()->390
            else->170
        }
        if(time-checked>=interval){
            checked=time
            val proposals=propose().filter{
                // A dim candidate may recover an existing lock, never
                // establish one or keep refreshing one indefinitely.
                val continuation=prior.any{old->old.score>=.70f && near(old,it) && it.width/old.width in .75f..1.33f}
                val minimum=if(continuation).50f else .70f
                it.score in minimum..1.01f && it.width in 10f..min(small*.38f,max(w,h)*.125f) &&
                    it.height/it.width in .8f..1.85f && it.x in 0f..w.toFloat() && it.y in 0f..h.toFloat()
            }.sortedByDescending{it.score}
            val tried=ArrayList<FaceHint>(2)
            for(q in proposals){
                if(next.size==2 || tried.size==2)break
                if(next.any{near(q,it)} || tried.any{near(q,it)})continue
                tried.add(q)
                add(q)
            }
        }
        if(next.isNotEmpty()){hints=next;seen=time}
        return found
    }
}
