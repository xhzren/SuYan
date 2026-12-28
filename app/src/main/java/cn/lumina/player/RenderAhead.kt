package cn.lumina.player

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.MediaFormatUtil
import java.util.ArrayDeque
import kotlin.math.*

internal fun renderAhead(ctx:Context,queue:RenderQueue,source:Format,startUs:Long){
    val transfer=source.colorInfo?.colorTransfer
    if(transfer==C.COLOR_TRANSFER_ST2084 || transfer==C.COLOR_TRANSFER_HLG || source.drmInitData!=null)
        throw ExportProblem("仅普通 SDR 视频支持预渲染")
    val config=queue.config
    while(RoleStore.book==null && !RoleStore.failed)Thread.sleep(12)
    val book=RoleStore.book?:throw ExportProblem("角色库不可用")
    queue.ensureActive()
    config.book=book
    val plan=ExportPlan(ExportMode.DUAL,config.controls,0.5f,config.flags,book)
    val rotation=source.rotationDegrees
    val sw=max(1,(source.width*source.pixelWidthHeightRatio).roundToInt())
    val sh=source.height
    val encoder=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    try{
        val caps=encoder.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
        val size=packedLayout(if(rotation%180==0)sw else sh,if(rotation%180==0)sh else sw,
            caps.widthAlignment,caps.heightAlignment,caps::isSizeSupported)
        config.stacked=size.stacked
        val rate=if(source.frameRate>0)source.frameRate.roundToInt().coerceIn(1,120) else 30
        val output=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,size.w,size.h).apply{
            setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_FRAME_RATE,rate)
            setInteger(MediaFormat.KEY_BIT_RATE,caps.bitrateRange.clamp(
                (size.w*size.h*rate*.19).roundToInt().coerceIn(1_000_000,16_000_000)))
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
            if(Build.VERSION.SDK_INT>=29)setInteger(MediaFormat.KEY_MAX_B_FRAMES,0)
        }
        encoder.configure(output,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface=encoder.createInputSurface()
        try{
            encoder.start()
            withEncoderSurface(surface){submit->
                ExportRender(ctx,plan,size,rotation,exact=true).use{renderer->
                    renderer.open()
                    val input=MediaFormatUtil.createMediaFormatFromFormat(source).apply{
                        setInteger(MediaFormat.KEY_ROTATION,0)
                        if(Build.VERSION.SDK_INT>=29)setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP,0)
                    }
                    val decoder=MediaCodec.createDecoderByType(input.mime)
                    try{
                        decoder.configure(input,renderer.input,null,0)
                        decoder.start()
                        transcode(queue,startUs,decoder,encoder,renderer,submit)
                    }finally{decoder.release()}
                }
            }
        }finally{surface.release()}
    }finally{encoder.release()}
}

private fun transcode(queue:RenderQueue,startUs:Long,decoder:MediaCodec,encoder:MediaCodec,
                      renderer:ExportRender,submit:(Long)->Unit){
    val decoded=MediaCodec.BufferInfo()
    val encoded=MediaCodec.BufferInfo()
    val pending=ArrayDeque<Long>()
    var last=-1L
    var preRoll=-1
    var preRollTime=0L
    fun commit(pts:Long){
        queue.ensureActive()
        submit(pts)
        pending.addLast(pts)
    }
    fun paint(index:Int,pts:Long){
        decoder.releaseOutputBuffer(index,true)
        renderer.render(pts,::commit)
        last=pts
    }
    var inputEnded=false
    var decoderEnded=false
    var since=SystemClock.elapsedRealtime()
    while(true){
        queue.ensureActive()
        var moved=false
        val index=encoder.dequeueOutputBuffer(encoded,if(decoderEnded)10000L else 0L)
        if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
            queue.format=MediaFormatUtil.createFormatFromMediaFormat(encoder.outputFormat).buildUpon()
                .setRotationDegrees(0).setPixelWidthHeightRatio(1f).setMaxInputSize(4*1024*1024).build()
        }else if(index>=0){
            val chunk=try{
                if(encoded.size>0 && encoded.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0){
                    val data=requireNotNull(encoder.getOutputBuffer(index))
                    val bytes=ByteArray(encoded.size)
                    data.position(encoded.offset);data.get(bytes)
                    // Some encoders round the EGL clock. Publish the original
                    // PTS and reject dropped or reordered output.
                    val pts=pending.removeFirst()
                    check(abs(pts-encoded.presentationTimeUs)<1000L)
                    Packet(pts,bytes,encoded.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME!=0)
                }else null
            }finally{encoder.releaseOutputBuffer(index,false)}
            if(chunk!=null)queue.publish(chunk)
            if(encoded.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0){
                check(pending.isEmpty() && last>=0)
                return
            }
            moved=true
        }
        if(!decoderEnded){
            val next=queue.input.peek()
            if(!inputEnded && next!=null){
                val slot=decoder.dequeueInputBuffer(0)
                if(slot>=0){
                    queue.input.remove()
                    inputEnded=next.end
                    val dst=requireNotNull(decoder.getInputBuffer(slot))
                    dst.clear();dst.put(next.bytes)
                    decoder.queueInputBuffer(slot,0,next.bytes.size,next.pts,
                        if(next.end)MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    moved=true
                }
            }
            val i=decoder.dequeueOutputBuffer(decoded,if(moved)0L else 5000L)
            if(i>=0){
                val pts=decoded.presentationTimeUs
                // Keep at most one pre-roll buffer. When seeking inside
                // the last frame there may be no PTS at or after the target.
                val frame=decoded.size>0 && decoded.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0
                if(frame && pts>last){
                    if(preRoll>=0)decoder.releaseOutputBuffer(preRoll,false)
                    preRoll=-1
                    if(pts<startUs){preRoll=i;preRollTime=pts}
                    else paint(i,pts)
                }else decoder.releaseOutputBuffer(i,false)
                if(decoded.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0){
                    if(preRoll>=0)paint(preRoll,preRollTime)
                    renderer.finishPending()
                    encoder.signalEndOfInputStream()
                    decoderEnded=true
                }
                moved=true
            }
        }
        if(moved || (!inputEnded && queue.input.isEmpty()))since=SystemClock.elapsedRealtime()
        if(SystemClock.elapsedRealtime()-since>30000L)throw ExportProblem("预渲染超时")
    }
}
