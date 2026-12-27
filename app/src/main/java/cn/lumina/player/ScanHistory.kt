package cn.lumina.player

import android.util.AtomicFile
import java.io.*
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.SecretKey

internal fun digest(bytes:ByteArray):String {
    val alphabet="0123456789abcdef"
    return buildString(64){
        for(byte in MessageDigest.getInstance("SHA-256").digest(bytes)){
            val i=byte.toInt() and 255
            append(alphabet[i shr 4]);append(alphabet[i and 15])
        }
    }
}

// No source URI or image is needed to resume. The crop reconstructs the
// same avatar when an already analyzed frame is selected for review again.
internal data class FaceRegion(val x:Float,val y:Float,val side:Int){
    init {require(x in 0f..1f && y in 0f..1f && side in 1..960)}
}
internal data class FrameAnalysis(val candidate:VideoCandidate,val crop:FaceRegion)

internal object SampleCodec {
    fun encode(source:String,us:Long,hit:FrameAnalysis?):ByteArray {
        val bytes=ByteArrayOutputStream()
        DataOutputStream(bytes).use{d->
            d.writeInt(1);d.writeUTF(source);d.writeLong(us)
            d.writeBoolean(hit!=null)
            if(hit!=null){
                val c=hit.candidate
                RoleCodec.writeReference(d,c.ref)
                d.writeFloat(c.pose.side);d.writeFloat(c.pose.pitch)
                d.writeFloat(hit.crop.x);d.writeFloat(hit.crop.y);d.writeInt(hit.crop.side)
            }
        }
        return bytes.toByteArray()
    }
    // A valid null result represents a rejected frame. Invalid results
    // throw and are retried instead of poisoning a timestamp indefinitely.
    fun decode(bytes:ByteArray,source:String,us:Long):FrameAnalysis? =
        DataInputStream(bytes.inputStream()).use{d->
            require(d.readInt()==1 && d.readUTF()==source && d.readLong()==us)
            val hit=when(d.readUnsignedByte()){
                0->null
                1->{
                    val ref=RoleCodec.readReference(d)
                    val origin=requireNotNull(ref.origin)
                    require(origin.ptsUs==us && origin.source==source)
                    val pose=ViewPose(d.readFloat(),d.readFloat())
                    require(pose.side in -1f..1f && pose.pitch in -1f..1f && pose.category==ref.view)
                    FrameAnalysis(VideoCandidate(us/1000,ref,pose,origin.quality),
                        FaceRegion(d.readFloat(),d.readFloat(),d.readInt()))
                }
                else->throw IOException()
            }
            require(d.available()==0)
            hit
        }
}

internal class ScanHistory(private val root:File,private val source:String){
    companion object {
        private const val DIR="video-analysis-1"
        private const val TTL=7L*86400000
        private const val MAX_ENTRIES=2400
        private val generation=AtomicLong()
        @Synchronized fun clear(root:File):Boolean {
            generation.incrementAndGet()
            return runCatching{
                val dir=File(root,DIR)
                !dir.exists() || dir.deleteRecursively()
            }.getOrDefault(false)
        }
    }
    private val dir=File(root,DIR)
    private val token=generation.get()
    private val secret:SecretKey? by lazy {runCatching{RoleStore.key(true,"lumina.scans.1")}.getOrNull()}
    var available=true
        private set
    private fun entry(id:Long)=AtomicFile(File(dir,digest("$source/$id".toByteArray())))
    private fun load(id:Long):ByteArray?=synchronized(Companion){
        if(token!=generation.get())return null
        val file=entry(id)
        if(!file.baseFile.isFile)return null
        if(System.currentTimeMillis()-file.baseFile.lastModified()>TTL){file.delete();return null}
        runCatching{RoleStore.decrypt(file,requireNotNull(secret))}.getOrNull()
    }
    private var writes=0
    private fun put(id:Long,data:ByteArray)=synchronized(Companion){
        if(token==generation.get() && available)try{
            if(writes++%96==0){
                val now=System.currentTimeMillis()
                val files=dir.listFiles().orEmpty().sortedBy{it.lastModified()}
                files.forEachIndexed{i,f->if(now-f.lastModified()>TTL || i<files.size-MAX_ENTRIES+96)f.delete()}
            }
            RoleStore.encrypt(entry(id),data,requireNotNull(secret))
        }catch(_:Exception){available=false}
    }
    fun last(duration:Long):ClipPlan?=runCatching{
        val bytes=load(-1)?:return null
        DataInputStream(bytes.inputStream()).use{d->
            require(d.readUTF()==source)
            ClipPlan(d.readLong(),d.readLong(),ScanDepth.entries[d.readUnsignedByte()]).also{require(it.end<=duration)}
        }
    }.getOrNull()
    fun remember(plan:ClipPlan){
        val bytes=ByteArrayOutputStream()
        DataOutputStream(bytes).use{d->
            d.writeUTF(source);d.writeLong(plan.start);d.writeLong(plan.end);d.writeByte(plan.depth.ordinal)
        }
        put(-1,bytes.toByteArray())
    }
    fun invalidate(us:Long)=synchronized(Companion){
        if(token==generation.get())entry(us).delete()
    }
    fun find(us:Long):Result<FrameAnalysis?>?{
        val data=load(us)?:return null
        return runCatching{SampleCodec.decode(data,source,us)}.takeIf{it.isSuccess}
    }
    fun record(us:Long,hit:FrameAnalysis?)=put(us,SampleCodec.encode(source,us,hit))
}
