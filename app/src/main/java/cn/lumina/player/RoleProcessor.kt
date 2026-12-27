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
    internal val pose:ViewPose?=null)
internal class SkinMatte(val token:Any,val time:Long,val bytes:ByteBuffer){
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

internal class SkinModel(assets:AssetManager):AutoCloseable {
    private val buffer=assets.open("selfie.tflite").use{it.readBytes()}.let{bytes->
        direct(bytes.size).apply{put(bytes);rewind()}
    }
    private val model=Interpreter(buffer,Interpreter.Options().setNumThreads(1))
    private val rgb=direct(256*256*3*4).asFloatBuffer()
    private val result=direct(256*256*6*4).asFloatBuffer()
    fun predict(p:FloatArray,frame:ByteBuffer,w:Int,h:Int,prior:SkinMatte?):ByteBuffer{
        FaceCrop.portrait(p,w,h).sample(frame,w,h,rgb,true)
        result.clear();model.run(rgb,result);result.rewind()
        val mask=direct(256*256)
        for(i in 0 until 256*256){
            // Six logits. Evaluate only the softmax probability of face skin.
            val face=result.get(i*6+3)
            var sum=1f
            for(c in 0..5)if(c!=3)sum+=exp((result.get(i*6+c)-face).coerceIn(-16f,16f))
            val value=(255f/sum).roundToInt()
            val old=prior?.bytes?.get(i)?.toInt()?.and(255)?:value
            mask.put(((value*3+old)/4).toByte())
        }
        mask.rewind()
        return mask
    }
    override fun close()=model.close()
}

// One pending inference at most. The detector never waits for segmentation.
// Crop in the coordinate system of the two outer eye corners. Reproject it
// with the displayed mesh so the matte moves with the head between samples.
private class SkinWorker(private val assets:AssetManager,private val notify:(String)->Unit,
                         private val repaint:()->Unit):AutoCloseable {
    private val queue=Executors.newSingleThreadExecutor()
    private val busy=AtomicBoolean()
    private var model:SkinModel?=null
    private var copy:ByteBuffer?=null
    @Volatile var results:SkinResults?=null
        private set
    @Volatile private var disabled=false

    fun submit(tokens:List<Any>,time:Long,points:List<FloatArray>,pixels:ByteBuffer,w:Int,h:Int){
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
        // Only this copy uses the detector's borrowed buffer.
        val frame=copy?.takeIf{it.capacity()==pixels.limit()}?:direct(pixels.limit()).also{copy=it}
        frame.clear();frame.put(pixels.duplicate().apply{rewind()});frame.flip()
        queue.execute {
            try{
                if(model==null){
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    model=SkinModel(assets)
                }
                for(index in jobs){
                    val token=tokens[index]
                    val p=points[index]
                    val last=latest(token)
                    val prior=last?.takeIf{it.token===token && time-it.time in 0..420}
                    val mask=model!!.predict(p,frame,w,h,prior)
                    val pair=SkinResults(SkinMatte(token,time,mask),last)
                    if(token is SkinSlot)token.results=pair else results=pair
                }
                repaint()
            }catch(_:Throwable){
                disabled=true
                notify("AI 分割不可用，继续使用人脸网格")
            }finally{busy.set(false)}
        }
    }

    override fun close(){
        queue.execute{model?.close();model=null;results=null}
        queue.shutdown()
    }
}

internal class RoleProcessor(private val assets:AssetManager,private val notify:(String)->Unit,
                             private val repaint:()->Unit):AutoCloseable {
    private var role:Role?=null
    private var identity:IdentityModel?=null
    @Volatile private var skin:SkinWorker?=null
    private val gate=RoleGate()
    private val poses=RolePoseFilter()
    private val association=SkinAssociation()
    private var failed=false
    fun matteFor(token:Any?,target:Long)=skin?.results?.forFrame(token,target)

    fun filter(sample:Sample,book:Catalog?,pixels:ByteBuffer,w:Int,h:Int,debug:Boolean=false,segment:Boolean=false):Sample {
        val selected=book?.current
        if(role!==selected){
            close()
            role=selected;failed=false
        }
        if(book!=null && selected==null){
            if(!segment){association.clear();return sample}
            val next=association.assign(sample)
            if(next.slots.isNotEmpty()){
                val worker=skin?:SkinWorker(assets,notify,repaint).also{skin=it}
                worker.submit(next.slots,sample.time,next.faces,pixels,w,h)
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
            val projected=selected.project(p,w,h,pose)
            val worker=skin?:SkinWorker(assets,notify,repaint).also{skin=it}
            worker.submit(listOf(gate.token),sample.time,listOf(projected),pixels,w,h)
            // A bridged gap is a tracked position, not a fresh detection.
            val captured=if(debug && sample.faces.any{it===p})p else null
            sample.copy(faces=listOf(projected),match=RoleMatch(gate.token,captured,best,pose))
        }catch(_:Throwable){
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
