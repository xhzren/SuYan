package cn.lumina.player

import android.content.res.AssetManager
import android.util.Log
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

// Android adaptation of Framegen v7s (Monzik Allen, MIT code).
// The original unmodified weights require personal/non-commercial use.
// Evaluate only the motion trunk at t=.5, then resample full-size textures on GLES.
class Motion(assets:AssetManager):AutoCloseable {
    private val model:ByteBuffer
    private val network:Interpreter
    private val input=direct(48*48*6*4)
    private val result=direct(24*24*5*4)
    val packed=direct(24*24*4)
    val mask=direct(24*24)
    val frame=direct(48*48*4)
    private val prev=ByteArray(frame.capacity())
    private var primed=false
    init {
        fun bytes(name:String)=assets.open("motion/"+name).use { it.readBytes() }
        val desc=JSONObject(String(bytes("rt_v7s.json")))
        val map=JSONObject(String(bytes("slots.json")))
        val graph=bytes("graph.tpl")
        model=direct(graph.size).apply { put(graph);rewind() }
        val weights=ByteBuffer.wrap(bytes("rt_v7s.bin")).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        fun source(name:String)=desc.getJSONObject(name).getInt("offset")
        // Fold the time-conditioning MLP into two temporary constant tensors.
        val h=FloatArray(64) { j -> max(0f,.5f*weights[source("film.0.weight")+j]+weights[source("film.0.bias")+j]) }
        for(k in 0 until 192){
            var f=weights[source("film.2.bias")+k]
            val o=source("film.2.weight")+64*k
            for(j in 0..63) f+=weights[o+j]*h[j]
            val s=if(k<96)"scale" else "shift"
            model.putFloat(map.getInt(s)+(k%96)*4,if(k<96) 1f+f else f)
        }
        val dest=model.asFloatBuffer()
        for(name in map.keys()){
            if(name=="scale"||name=="shift")continue
            val shape=desc.getJSONObject(name).getJSONArray("shape")
            val off=source(name)
            dest.position(map.getInt(name)/4)
            if(shape.length()==1){
                for(i in 0 until shape.getInt(0))dest.put(weights[off+i])
            }else{
                val transpose=name.contains("lastconv")
                val n=shape.getInt(0);val c=shape.getInt(1);val area=shape.getInt(2)*shape.getInt(3)
                for(o in 0 until if(transpose)c else n)
                    for(k in 0 until area) for(i in 0 until if(transpose)n else c){
                        val j=if(transpose)i*c+o else o*c+i
                        dest.put(weights[off+j*area+k])
                    }
            }
        }
        network=Interpreter(model,Interpreter.Options().setNumThreads(2))
        network.run(input,result)
        Log.i("Lumina","Motion model ready")
    }
    fun reset(){primed=false}
    fun compute():Boolean{
        var diff=0
        input.rewind()
        val ib=input.asFloatBuffer()
        for(i in prev.indices step 4){
            for(j in 2 downTo 0)ib.put((prev[i+j].toInt() and 255)/255f)
            for(j in 2 downTo 0){
                val next=frame.get(i+j).toInt() and 255
                ib.put(next/255f)
                diff+=abs(next-(prev[i+j].toInt() and 255))
            }
        }
        frame.rewind();frame.get(prev);frame.rewind()
        if(!primed){primed=true;return false}
        if(diff<48*48*2 || diff>48*48*150)return false
        input.rewind();result.rewind()
        network.run(input,result);result.rewind()
        packed.clear();mask.clear()
        repeat(24*24){
            repeat(4){ packed.put((128+result.float*20).roundToInt().coerceIn(0,255).toByte()) }
            mask.put((255f/(1f+exp(-result.float))).roundToInt().toByte())
        }
        packed.flip();mask.flip()
        return true
    }
    override fun close()=network.close()
}
