package cn.lumina.player

import android.content.res.AssetManager
import android.os.Process
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.*

// A non-null match marks restricted playback. No token means explicitly
// rejected: the mesh must drop its old track even on a same-position cut.
class RoleMatch @JvmOverloads internal constructor(internal val token:Any?,
    internal val captured:FloatArray?=null,internal val score:Float?=null,
    internal val pose:ViewPose?=null,internal val roleId:String?=null,internal val otherFace:OtherFace?=null)
internal class SkinMatte(val token:Any,val time:Long,val bytes:ByteBuffer,prior:SkinMatte?=null,
                         val complexion:Complexion=Complexion.NONE){
    // The eye-aligned crop has outer corners (88,104) and (168,104).
    // Sample interiors away from eyes/lips. A globally uncertain mask is
    // not evidence of local coverage. Never retain a chain of old mattes.
    private val start=FloatArray(4)
    private val cover=FloatArray(4)
    init {
        if(bytes.limit()==256*256){
            fun mean(cx:Int,cy:Int):Float {
                var sum=0
                for(y in cy-10..cy+10 step 4)for(x in cx-10..cx+10 step 4)
                    sum+=bytes.get(y*256+x).toInt() and 255
                return sum/(36f*255f)
            }
            val skin=floatArrayOf(mean(98,130),mean(158,130),mean(128,165),mean(128,80))
            val support=((skin.max()-.55f)/.30f).coerceIn(0f,1f)
            val prev=prior?.takeIf{it.token===token && time-it.time in 1L..420L}
            for(i in cover.indices){
                val loss=((.55f-skin[i])/.45f).coerceIn(0f,1f)
                val target=.62f*support*loss
                start[i]=prev?.occlusion(i,time)?:0f
                cover[i]=start[i]+(target-start[i]).coerceIn(-.25f,.28f)
            }
        }
    }
    // Interpolate on the video clock. An asynchronous mask swap must not
    // change a whole cheek at once. Old or future frames have no effect.
    fun occlusion(i:Int,target:Long):Float {
        val t=((target-time)/110f).coerceIn(0f,1f)
        return (start[i]+t*(cover[i]-start[i]))*weightAt(target)
    }
    fun weightAt(target:Long):Float {
        val age=target-time
        return if(age<0)0f else ((480f-age)/200f).coerceIn(0f,1f)
    }
}

// Film can still be displaying the previous frame when the worker finishes
// the latest one. Publish both masks together, just like the face samples.
internal class SkinResults(val newest:SkinMatte,private val older:SkinMatte?){
    fun forFrame(token:Any?,target:Long):SkinMatte? {
        val matte=if(newest.time<=target)newest else older
        return matte?.takeIf{it.token===token && it.weightAt(target)>0f}
    }
}

internal class SkinModel(assets:AssetManager,threads:Int=1):AutoCloseable {
    private val buffer=assets.open("selfie.tflite").use{it.readBytes()}.let{bytes->
        direct(bytes.size).apply{put(bytes);rewind()}
    }
    private val model=Interpreter(buffer,Interpreter.Options().setNumThreads(threads).apply{
        if(threads>1)setUseXNNPACK(true)
    })
    private val rgb=direct(256*256*3*4).asFloatBuffer()
    private val result=direct(256*256*6*4).asFloatBuffer()
    private val row=FloatArray(256*6)
    fun predict(p:FloatArray,frame:ByteBuffer,w:Int,h:Int,token:Any,time:Long,
                prior:SkinMatte?,tonePrior:SkinMatte?=prior):SkinMatte{
        FaceCrop.portrait(p,w,h).sample(frame,w,h,rgb,true)
        result.clear();model.run(rgb,result);result.rewind()
        val mask=direct(256*256)
        for(i in 0 until 256*256){
            // Six logits. Evaluate only the softmax probability of face skin.
            val offset=(i%256)*6
            if(offset==0)result.get(row)
            val face=row[offset+3]
            var sum=1f
            for(c in 0..5)if(c!=3){
                sum+=exp((row[offset+c]-face).coerceIn(-16f,16f))
                // Remaining positive terms cannot change a rounded zero.
                if(sum>511f)break
            }
            val value=(255f/sum).roundToInt()
            val old=prior?.bytes?.get(i)?.toInt()?.and(255)?:value
            mask.put(((value*3+old)/4).toByte())
        }
        mask.rewind()
        val tone=Complexion.measure(rgb,mask).filtered(tonePrior,token,time)
        return SkinMatte(token,time,mask,prior,tone)
    }
    override fun close()=model.close()
}

// One pending inference at most. The detector never waits for segmentation.
// Crop in the coordinate system of the two outer eye corners. Reproject it
// with the displayed mesh so the matte moves with the head between samples.
private class SkinWorker(private val assets:AssetManager,private val notify:(String)->Unit,
                         private val repaint:()->Unit,private val offline:Boolean):AutoCloseable {
    private val queue=Executors.newSingleThreadExecutor()
    private val busy=AtomicBoolean()
    private var model:SkinModel?=null
    private var copy:ByteBuffer?=null
    @Volatile var results:SkinResults?=null
        private set
    @Volatile private var disabled=false

    fun submit(tokens:List<Any>,time:Long,points:List<FloatArray>,pixels:ByteBuffer,w:Int,h:Int,history:DelayAnalysis?){
        if(disabled || tokens.isEmpty() || !busy.compareAndSet(false,true))return
        fun latest(token:Any)=if(token is SkinSlot)token.results?.newest else results?.newest
        val jobs=tokens.indices.filter{i->
            val token=tokens[i]
            val last=latest(token)
            val p=points[i]
            val span=hypot((p[66]-p[526])*w,(p[67]-p[527])*h)
            // Don't turn a tiny, mostly interpolated crop into a hard veto.
            (token !is SkinSlot || span>=18f) &&
                (last==null || last.token!==token || time-last.time !in 0 until 105L)
        }
        if(jobs.isEmpty()){busy.set(false);return}
        // Export owns its frame until all inference finishes. The live
        // detector lends a buffer only for the duration of this method.
        val frame=if(offline)pixels else {
            val tmp=copy?.takeIf{it.capacity()==pixels.limit()}?:direct(pixels.limit()).also{copy=it}
            tmp.clear();tmp.put(pixels.duplicate().apply{rewind()});tmp.flip()
            tmp
        }
        val run=Runnable {
            try{
                if(model==null){
                    if(!offline)Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    model=SkinModel(assets)
                }
                for(index in jobs){
                    val token=tokens[index]
                    val p=points[index]
                    val last=latest(token)
                    val prior=last?.takeIf{it.token===token && time-it.time in 0..420}
                    val matte=model!!.predict(p,frame,w,h,token,time,prior)
                    val pair=SkinResults(matte,last)
                    history?.add(pair.newest)
                    if(token is SkinSlot)token.results=pair else results=pair
                }
                repaint()
            }catch(e:Throwable){
                disabled=true
                notify("AI 分割不可用，继续使用人脸网格")
            }finally{busy.set(false)}
        }
        if(offline)run.run() else queue.execute(run)
    }

    override fun close(){
        val release=Runnable{model?.close();model=null;results=null}
        if(offline)release.run() else queue.execute(release)
        queue.shutdown()
    }
}

internal class RoleProcessor(private val assets:AssetManager,private val notify:(String)->Unit,
                             private val repaint:()->Unit,private val offline:Boolean=false,private val exact:Boolean=false):AutoCloseable {
    private var role:Role?=null
    private var identity:IdentityModel?=null
    @Volatile private var skin:SkinWorker?=null
    private val gate=RoleGate()
    private val poses=RolePoseFilter()
    private val association=SkinAssociation()
    private var failed=false
    fun matteFor(token:Any?,target:Long)=skin?.results?.forFrame(token,target)

    fun filter(sample:Sample,book:Catalog?,pixels:ByteBuffer,w:Int,h:Int,debug:Boolean=false,segment:Boolean=false,
               history:DelayAnalysis?=null):Sample {
        val selected=book?.current
        if(role!==selected){
            close()
            role=selected;failed=false
        }
        if(book!=null && selected==null){
            // The buffered renderer segments after tracking, on the exact
            // coordinates that will be used to sample the matte.
            if(!segment || exact){association.clear();return sample}
            val next=association.assign(sample)
            if(next.slots.isNotEmpty()){
                val worker=skin?:SkinWorker(assets,notify,repaint,offline).also{skin=it}
                worker.submit(next.slots,sample.time,next.faces,pixels,w,h,history)
            }
            return next
        }
        var best:Float?=null
        fun rejected()=sample.copy(faces=emptyList(),match=RoleMatch(null,score=best))
        if(selected==null || failed)return rejected()
        return try{
            val p=gate.select(sample.faces,sample.guide!!,sample.time,sample.epoch){face->
                val model=identity?:IdentityModel(assets.open("sface.onnx").use{it.readBytes()}).also{identity=it}
                val value=model.vector(face,pixels,w,h)?.let(selected::score)
                if(debug && value!=null && value.isFinite())best=max(value,best?:value)
                value?:-1f
            }?:return rejected()
            val pose=poses.observe(gate.token,sample.time,ViewPose.from(p,w,h))
            val projected=selected.project(p,w,h,pose,sample.content)
            if(!exact){
                val worker=skin?:SkinWorker(assets,notify,repaint,offline).also{skin=it}
                worker.submit(listOf(gate.token),sample.time,listOf(projected),pixels,w,h,history)
            }
            // A bridged gap is a tracked position, not a fresh detection.
            val captured=if(debug && sample.faces.any{it===p})p else null
            sample.copy(faces=listOf(projected),match=RoleMatch(gate.token,captured,best,pose,selected.id,gate.otherFace))
        }catch(e:Throwable){
            if(exact)throw e
            failed=true;gate.clear()
            notify("角色识别不可用，已保留原画")
            rejected()
        }
    }
    override fun close(){
        association.clear();gate.clear();skin?.close();skin=null
        identity?.close();identity=null
    }
}

internal fun SkinMatte?.forRender(time:Long,exact:Boolean)=this?.takeIf{!exact || it.time==time}
