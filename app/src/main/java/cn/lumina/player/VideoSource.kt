package cn.lumina.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.system.Os
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.UUID
import kotlin.math.*

internal data class VideoSource(val uri:Uri,val duration:Long,val id:String,val reusable:Boolean){
    companion object {
        fun open(ctx:Context,uri:Uri):VideoSource {
            require(uri.scheme=="content")
            val meta=MediaMetadataRetriever()
            val description=try{
                meta.setDataSource(ctx,uri)
                fun value(k:Int)=meta.extractMetadata(k)?.toLongOrNull()?:0L
                longArrayOf(value(MediaMetadataRetriever.METADATA_KEY_DURATION),
                    value(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                    value(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT),
                    value(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION))
            }finally{meta.release()}
            if(description[0] !in 1..Long.MAX_VALUE/1000)throw PhotoProblem("无法读取视频时长")
            // Bounded I/O even on multi-GB media. Never share entries by
            // basename, duration alone, or a provider's recyclable content URI.
            val key=runCatching{
                val bytes=ByteArrayOutputStream()
                DataOutputStream(bytes).use{sink->
                    description.forEach{sink.writeLong(it)}
                    requireNotNull(ctx.contentResolver.openAssetFileDescriptor(uri,"r")).use{file->
                        val size=file.length
                        require(size>0)
                        sink.writeLong(size)
                        val buffer=ByteArray(min(32768L,size).toInt())
                        for(i in 0..4){
                            val offset=file.startOffset+(size-buffer.size)/4*i
                            var read=0
                            while(read<buffer.size){
                                val n=Os.pread(file.fileDescriptor,buffer,read,buffer.size-read,offset+read)
                                require(n>0)
                                read+=n
                            }
                            sink.write(buffer)
                        }
                    }
                }
                digest(bytes.toByteArray())
            }.getOrNull()
            return VideoSource(uri,description[0],key?:digest(UUID.randomUUID().toString().toByteArray()),key!=null)
        }
    }
}

internal class ClipReader:AutoCloseable {
    private val frames=MediaMetadataRetriever()
    private val track=MediaExtractor()
    fun open(ctx:Context,video:VideoSource){
        frames.setDataSource(ctx,video.uri)
        track.setDataSource(ctx,video.uri,null)
        val i=(0 until track.trackCount).firstOrNull{
            track.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/")==true
        }?:throw PhotoProblem("未找到可用的视频轨道")
        track.selectTrack(i)
    }
    // Resolve before decoding or consulting history. A request near a cut
    // must never borrow a frame before the start or at the exclusive end.
    fun resolve(plan:ClipPlan,ms:Long):Long?{
        val target=ms*1000
        track.seekTo(target,MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        var best:Long?=null
        var past=0
        while(true){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val time=track.sampleTime
            if(time<0)break
            if(plan.accepts(time) && (best==null || abs(time-target)<abs(best-target)))best=time
            // Look beyond the first later sample to include reordered B frames.
            if(time==target || time>target && ++past>=8 || !track.advance())break
        }
        return best
    }
    // Get adjacent presentation timestamps, not three independently rounded
    // requests that may all decode to one frame. Allow for reordered B frames.
    fun neighbors(plan:ClipPlan,us:Long):List<Long>{
        track.seekTo(max(0L,us-120_000L),MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val found=sortedSetOf<Long>()
        var past=0
        for(i in 0 until 1200){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val at=track.sampleTime
            if(at<0)break
            if(plan.accepts(at) && abs(at-us)<=250_000L)found+=at
            if(at>us && ++past>=10 || !track.advance())break
        }
        return adjacentTimes(found.toList(),us)
    }
    fun read(us:Long):Bitmap? {
        val original=try{
            if(Build.VERSION.SDK_INT>=27)frames.getScaledFrameAtTime(us,MediaMetadataRetriever.OPTION_CLOSEST,960,960)
            else frames.getFrameAtTime(us,MediaMetadataRetriever.OPTION_CLOSEST)
        }catch(_:IllegalArgumentException){null}?:return null
        val size=max(original.width,original.height)
        if(size<=960)return original
        val scale=960f/size
        return try{Bitmap.createScaledBitmap(original,max(1,(original.width*scale).roundToInt()),
            max(1,(original.height*scale).roundToInt()),true)}finally{original.recycle()}
    }
    override fun close(){try{frames.release()}finally{track.release()}}
}

internal data class ScanUpdate(val done:Int,val total:Int,val at:Long,val analyzed:Int,val reused:Int,val duplicates:Int,
    val rejected:Int,val unreadable:Int,val choices:List<RoleImport.Choice>,val preview:ByteArray?,
    val status:String,val historyOk:Boolean)
