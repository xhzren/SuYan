package cn.lumina.player

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.SystemClock
import java.io.File
import kotlin.math.min

// Keep AAC lossless. For another decodable audio format, prepare a single
// temporary AAC track before opening the two video codecs. Memory use stays
// bounded and audio cannot starve the video encoder during slow inference.
internal fun withAudio(ctx:Context,uri:Uri,video:SourceTrack,range:MediaInterval?,write:(SourceTrack?,Long)->Unit){
    SourceTrack.open(ctx,uri,"audio/").use{src->
        if(src==null){write(null,0L);return}
        val shift=if(video.firstUs>0 && src.firstUs==0L)try{
            ctx.contentResolver.openAssetFileDescriptor(uri,"r")?.use{fd->
                if(fd.startOffset!=0L)0L else fd.createInputStream().use{stream->
                    Mp4Timing.audioShift(stream.channel,video.format.intOr("track-id",-1),video.firstUs,
                        src.format.intOr("track-id",-1),src.firstUs)
                }
            }?:0L
        }catch(_:Exception){0L} else 0L
        // Seek on the extractor's audio clock. The muxer then maps each
        // packet back to the same presentation origin as decoded pictures.
        val clip=range?.let{MediaInterval(it.fromUs-shift,it.untilUs-shift)}
        val aac=src.format.mime==MediaFormat.MIMETYPE_AUDIO_AAC
        if(clip!=null){
            val input=src.input
            // Keep compressed AAC packets intact. Decode a little pre-roll
            // for formats such as MP3, then trim PCM on sample boundaries.
            val seek=clip.fromUs-(if(aac)0L else 200000L)
            if(seek>src.firstUs)input.seekTo(seek,android.media.MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            if(aac)while(input.sampleTrackIndex>=0 && input.sampleTime<clip.fromUs){
                checkExport()
                if(!input.advance())break
            }
            if(input.sampleTrackIndex<0 || input.sampleTime>=clip.untilUs){write(null,0L);return}
        }
        if(aac){write(src,shift);return}
        val file=ExportCache.create(ctx,".m4a")
        try{
            val first=convertAudio(src,file,clip)?:run{write(null,0L);return}
            val converted=SourceTrack.open(ctx,Uri.fromFile(file),"audio/")
                ?:throw ExportProblem("音轨转换失败，可选择导出原片")
            converted.use{write(it,first-it.firstUs+shift)}
        }finally{file.delete()}
    }
}

private fun convertAudio(source:SourceTrack,file:File,clip:MediaInterval?):Long?{
    val decoder=MediaCodec.createDecoderByType(source.format.mime)
    try{
        decoder.configure(source.format,null,null,0)
        decoder.start()
        val info=MediaCodec.BufferInfo()
        var aac:AacWriter?=null
        var first:Long?=null
        try{
            var last=SystemClock.elapsedRealtime()
            while(true){
                checkExport()
                val fed=source.feed(decoder)
                val i=decoder.dequeueOutputBuffer(info,if(fed)0 else 10000L)
                if(i<0){
                    if(fed)last=SystemClock.elapsedRealtime()
                    if(SystemClock.elapsedRealtime()-last>30000)throw ExportProblem("音频解码超时")
                    continue
                }
                last=SystemClock.elapsedRealtime()
                try{
                    if(info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0){
                        val pcm=requireNotNull(decoder.getOutputBuffer(i))
                        var pts=info.presentationTimeUs
                        if(clip!=null){
                            if(pts>=clip.untilUs)break
                            val format=decoder.outputFormat
                            val stride=format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)*2
                            val rate=format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            val count=pcm.remaining()/stride
                            val start=clip.pcmIndex(clip.fromUs,pts,rate,count)
                            val end=clip.pcmIndex(clip.untilUs,pts,rate,count)
                            pcm.limit(pcm.position()+end*stride)
                            pcm.position(pcm.position()+start*stride)
                            pts+=start*1000000L/rate
                        }
                        if(pcm.hasRemaining()){
                            val writer=aac?:AacWriter(decoder.outputFormat).also{aac=it;it.open(file)}
                            val base=first?: (if(clip==null)source.firstUs else pts).also{first=it}
                            writer.write(pcm,pts-base)
                        }
                    }
                }finally{decoder.releaseOutputBuffer(i,false)}
                if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)break
            }
            if(clip!=null && first==null)return null
            (aac?:throw ExportProblem("未能解码音轨，可选择导出原片")).finish()
            return first
        }finally{aac?.close()}
    }finally{decoder.release()}
}

private class AacWriter(input:MediaFormat):AutoCloseable {
    private val rate=input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    private val channels=input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    private val stride=channels*2
    init{
        if(channels !in 1..2 || input.intOr(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT)!=AudioFormat.ENCODING_PCM_16BIT)
            throw ExportProblem("音轨转换仅支持单声道或双声道 PCM 16 位，请导出原片")
    }
    private val codec=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private lateinit var mux:MediaMuxer
    private var track=-1
    private val info=MediaCodec.BufferInfo()
    private var endUs=0L
    private var active=SystemClock.elapsedRealtime()
    fun open(file:File){
        val format=MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,rate,channels).apply{
            setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE,channels*80000)
        }
        codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        mux=MediaMuxer(file.path,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    // Drain between each input request. A decoder buffer can be larger
    // than an encoder buffer, so split only at whole PCM sample boundaries.
    private fun drain(final:Boolean=false){
        while(true){
            checkExport()
            if(SystemClock.elapsedRealtime()-active>30000L)throw ExportProblem("音频编码超时")
            val i=codec.dequeueOutputBuffer(info,if(final)10000L else 0L)
            when(i){
                MediaCodec.INFO_TRY_AGAIN_LATER->if(!final)return
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED->{track=mux.addTrack(codec.outputFormat);mux.start()}
                else->if(i>=0){
                    try{
                        if(info.size>0 && info.presentationTimeUs>=0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0)
                            mux.writeSampleData(track,requireNotNull(codec.getOutputBuffer(i)),info)
                        if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)return
                    }finally{codec.releaseOutputBuffer(i,false)}
                    active=SystemClock.elapsedRealtime()
                }
            }
        }
    }
    private fun acquire():Int{
        while(true){
            drain()
            val i=codec.dequeueInputBuffer(10000L)
            if(i>=0){active=SystemClock.elapsedRealtime();return i}
        }
    }
    fun write(pcm:java.nio.ByteBuffer,timeUs:Long){
        val end=pcm.limit()
        var samples=0
        while(pcm.hasRemaining()){
            val i=acquire()
            val buf=requireNotNull(codec.getInputBuffer(i))
            buf.clear()
            val n=min(pcm.remaining(),buf.remaining())/stride*stride
            check(n>0)
            pcm.limit(pcm.position()+n)
            buf.put(pcm)
            pcm.limit(end)
            codec.queueInputBuffer(i,0,n,timeUs+samples*1000000L/rate,0)
            samples+=n/stride
        }
        endUs=timeUs+samples*1000000L/rate
    }
    fun finish(){
        codec.queueInputBuffer(acquire(),0,0,endUs,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(true)
        mux.stop()
    }
    override fun close(){
        try{codec.release()}finally{if(::mux.isInitialized)mux.release()}
    }
}
