package cn.lumina.player

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.math.*

// Files belong to this process. Clear abandoned work once after process
// death without deleting another active export or a pending document save.
internal object ExportCache {
    private var initialized=false
    @Synchronized fun create(ctx:Context,suffix:String):File {
        val dir=File(ctx.cacheDir,"movie-export")
        dir.mkdirs()
        if(!initialized){
            dir.listFiles()?.filter{it.isFile && it.name.startsWith("suyan-")}?.forEach{it.delete()}
            initialized=true
        }
        return File.createTempFile("suyan-",suffix,dir)
    }
}

internal fun checkExport(){
    if(Thread.currentThread().isInterrupted)throw InterruptedException()
}

// Both an original and a rendered movie use this exact byte-copy path.
// Only signal completion after reaching EOF and verifying the byte count.
internal fun copyExport(input:InputStream,output:OutputStream,length:Long,progress:(Int)->Unit){
    val bytes=ByteArray(256*1024)
    var copied=0L
    var last=-1
    while(true){
        checkExport()
        val n=input.read(bytes)
        if(n<0)break
        output.write(bytes,0,n)
        copied+=n
        if(length>0){
            val pct=(100.0*copied/length).toInt().coerceIn(0,99)
            if(pct!=last){progress(pct);last=pct}
        }
    }
    checkExport()
    if(copied==0L || (length>=0 && length!=copied))
        throw ExportProblem("文件复制不完整，请重新选择视频")
    progress(100)
}

internal fun MediaFormat.intOr(key:String,default:Int)=if(containsKey(key))getInteger(key) else default
internal val MediaFormat.mime get()=requireNotNull(getString(MediaFormat.KEY_MIME))

// A separate extractor per track lets the muxer interleave sound without
// retaining an entire video's worth of samples while the recognizer runs.
internal class SourceTrack(val format:MediaFormat,val input:MediaExtractor):AutoCloseable {
    companion object {
        fun open(ctx:Context,uri:Uri,kind:String):SourceTrack? {
            val src=MediaExtractor()
            try{
                src.setDataSource(ctx,uri,null)
                for(i in 0 until src.trackCount){
                    val f=src.getTrackFormat(i)
                    if(!f.mime.startsWith(kind))continue
                    src.selectTrack(i)
                    if(src.sampleTrackIndex>=0)return SourceTrack(f,src)
                    src.unselectTrack(i)
                }
            }catch(e:Throwable){src.release();throw e}
            src.release()
            return null
        }
    }
    val firstUs=input.sampleTime
    private var ended=false
    fun read(buffer:ByteBuffer):Int {
        if(input.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED!=0)
            throw ExportProblem("无法导出受保护的视频")
        buffer.clear()
        return input.readSampleData(buffer,0)
    }
    fun feed(codec:MediaCodec):Boolean {
        if(ended)return false
        val index=codec.dequeueInputBuffer(0)
        if(index<0)return false
        val time=input.sampleTime
        val n=if(input.sampleTrackIndex<0)-1 else read(requireNotNull(codec.getInputBuffer(index)))
        if(n<0){
            ended=true
            codec.queueInputBuffer(index,0,0,0L,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }else{
            codec.queueInputBuffer(index,0,n,time,0)
            input.advance()
        }
        return true
    }
    override fun close()=input.release()
}

// Both clocks keep their original offsets. Do not derive timestamps from
// frame number, decoder wall time or the playback speed.
private class MovieWriter(file:File,private val sound:SourceTrack?,private val origin:Long,private val durationUs:Long?):AutoCloseable {
    private val mux=MediaMuxer(file.path,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var video=-1
    private var audio=-1
    private val info=MediaCodec.BufferInfo()
    private val audioInfo=MediaCodec.BufferInfo()
    private val packet=ByteBuffer.allocateDirect(256*1024)
    private var written=0
    private var last=-1L
    private fun soundUntil(us:Long){
        val src=sound?:return
        val input=src.input
        while(input.sampleTrackIndex>=0 && input.sampleTime-origin<=us){
            checkExport()
            val time=input.sampleTime-origin
            if(durationUs!=null && time>=durationUs)break
            val n=src.read(packet)
            if(n<0)break
            if(n>0 && time>=0){
                audioInfo.set(0,n,time,MediaCodec.BUFFER_FLAG_KEY_FRAME)
                mux.writeSampleData(audio,packet,audioInfo)
            }
            if(!input.advance())break
        }
    }

    fun drain(codec:MediaCodec,finish:Boolean=false){
        var since=SystemClock.elapsedRealtime()
        while(true){
            checkExport()
            val i=codec.dequeueOutputBuffer(info,if(finish)10000L else 0L)
            when(i){
                MediaCodec.INFO_TRY_AGAIN_LATER->{
                    if(!finish)return
                    if(SystemClock.elapsedRealtime()-since>30000L)throw ExportProblem("视频编码超时")
                }
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED->{
                    check(video<0)
                    video=mux.addTrack(codec.outputFormat)
                    if(sound!=null)audio=mux.addTrack(sound.format)
                    mux.start()
                }
                else->if(i>=0){
                    try{
                        if(info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0){
                            check(video>=0 && info.presentationTimeUs>last)
                            last=info.presentationTimeUs
                            soundUntil(last)
                            mux.writeSampleData(video,requireNotNull(codec.getOutputBuffer(i)),info)
                            written++
                        }
                        if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)return
                    }finally{codec.releaseOutputBuffer(i,false)}
                    since=SystemClock.elapsedRealtime()
                }
            }
        }
    }

    fun finish(frames:Int,endUs:Long){
        if(frames==0 || written!=frames)throw ExportProblem("视频编码不完整，请更换兼容的视频重试")
        // Android otherwise guesses the last frame duration from the
        // penultimate one. This also gives single-frame clips a duration.
        if(endUs>last){
            info.set(0,0,endUs,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            mux.writeSampleData(video,packet,info)
        }
        soundUntil(Long.MAX_VALUE)
        mux.stop()
    }
    override fun close()=mux.release()
}

internal class VideoExport(private val ctx:Context,private val source:Uri,private val plan:ExportPlan){
    fun render(file:File,progress:(ExportStats)->Unit){
        require(source.scheme=="content" || source.scheme=="file")
        checkExport()
        val video=SourceTrack.open(ctx,source,"video/")?:throw ExportProblem("未找到视频轨道")
        video.use {
            val format=video.format
            val color=format.intOr(MediaFormat.KEY_COLOR_TRANSFER,0)
            if(color==MediaFormat.COLOR_TRANSFER_ST2084 || color==MediaFormat.COLOR_TRANSFER_HLG)
                throw ExportProblem("HDR 视频仅支持导出原片")
            val options=plan.options
            val clip=options.range?.absolute(video.firstUs)
            val mime=options.codec.mime
            val begin=SystemClock.elapsedRealtime()
            if(clip!=null && clip.fromUs>video.firstUs)
                video.input.seekTo(clip.fromUs,MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            withAudio(ctx,source,video,clip){sound,offset->
                val origin=clip?.fromUs?:min(video.firstUs,sound?.let{it.firstUs+offset}?:video.firstUs)
                val encoder=try{MediaCodec.createEncoderByType(mime)}
                    catch(_:Exception){throw ExportProblem("设备没有可用的 ${options.codec.label} 编码器，请更换编码格式")}
                try{
                    val rotation=format.intOr(MediaFormat.KEY_ROTATION,0)
                    val caps=encoder.codecInfo.getCapabilitiesForType(mime).videoCapabilities
                    val size=plan.layout(format.getInteger(MediaFormat.KEY_WIDTH),format.getInteger(MediaFormat.KEY_HEIGHT),
                        rotation,caps.widthAlignment,caps.heightAlignment,caps::isSizeSupported)
                    val rate=runCatching{format.getInteger(MediaFormat.KEY_FRAME_RATE)}.getOrDefault(30).coerceIn(1,120)
                    val bitrate=caps.bitrateRange.clamp(options.bitrate(size.w,size.h,rate))
                    val output=MediaFormat.createVideoFormat(mime,size.w,size.h).apply{
                        setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_FRAME_RATE,rate)
                        setInteger(MediaFormat.KEY_BIT_RATE,bitrate)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
                        if(Build.VERSION.SDK_INT>=29)setInteger(MediaFormat.KEY_MAX_B_FRAMES,0)
                    }
                    try{encoder.configure(output,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)}
                    catch(_:RuntimeException){throw ExportProblem("当前编码配置不可用，请降低分辨率或切换为 H.264")}
                    val surface=encoder.createInputSurface()
                    try{
                        encoder.start()
                        MovieWriter(file,sound,origin-offset,clip?.durationUs).use{writer->
                            val count=withVideo(video,rotation,size,surface,encoder,writer,origin,clip){frames,pts,duration->
                                progress(ExportStats(size,bitrate,frames,SystemClock.elapsedRealtime()-begin,pts,duration))
                            }
                            checkExport()
                            encoder.signalEndOfInputStream()
                            writer.drain(encoder,true)
                            val end=if(format.containsKey(MediaFormat.KEY_DURATION))
                                video.firstUs-origin+format.getLong(MediaFormat.KEY_DURATION) else -1L
                            if(count==0)throw ExportProblem("所选区间没有可导出的视频帧，请扩大范围")
                            val stop=if(clip==null)end else if(end>0)min(end,clip.durationUs) else clip.durationUs
                            writer.finish(count,stop)
                        }
                    }finally{surface.release()}
                }finally{encoder.release()}
            }
        }
    }

    private fun withVideo(video:SourceTrack,rotation:Int,size:VideoSizePx,output:Surface,
                          encoder:MediaCodec,writer:MovieWriter,origin:Long,clip:MediaInterval?,progress:(Int,Long,Long)->Unit):Int {
        val f=video.format
        val duration=clip?.durationUs?:if(f.containsKey(MediaFormat.KEY_DURATION))f.getLong(MediaFormat.KEY_DURATION) else 0L
        // Bake display rotation once into the pixels, including both panes.
        f.setInteger(MediaFormat.KEY_ROTATION,0)
        if(Build.VERSION.SDK_INT>=29)f.setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP,0)
        var frames=0
        withEncoderSurface(output){submit->
            ExportRender(ctx,plan,size,rotation).use{renderer->
                renderer.open()
                val decoder=MediaCodec.createDecoderByType(f.mime)
                try{
                    decoder.configure(f,renderer.input,null,0)
                    decoder.start()
                    val info=MediaCodec.BufferInfo()
                    var last=-1L
                    var updated=0L
                    var since=SystemClock.elapsedRealtime()
                    while(true){
                        checkExport()
                        writer.drain(encoder)
                        val fed=video.feed(decoder)
                        val i=decoder.dequeueOutputBuffer(info,if(fed)0L else 10000L)
                        if(i<0){
                            if(fed)since=SystemClock.elapsedRealtime()
                            if(SystemClock.elapsedRealtime()-since>30000L)throw ExportProblem("视频解码超时")
                            continue
                        }
                        // Stop on ordered decoded output, never on a compressed B-frame's input PTS.
                        val pts=info.presentationTimeUs-origin
                        val picture=info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0
                        val render=picture && pts>last && (clip==null || clip.accepts(info.presentationTimeUs))
                        decoder.releaseOutputBuffer(i,render)
                        if(picture && clip!=null && info.presentationTimeUs>=clip.untilUs)break
                        if(render){
                            renderer.render(pts)
                            checkExport()
                            submit(pts)
                            frames++;last=pts
                            val now=SystemClock.elapsedRealtime()
                            if(frames==1 || now-updated>=400L){
                                progress(frames,pts,duration)
                                updated=now
                            }
                        }
                        if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)break
                        since=SystemClock.elapsedRealtime()
                    }
                    progress(frames,last.coerceAtLeast(0),duration)
                }finally{decoder.release()}
            }
        }
        return frames
    }
}
