package cn.lumina.player

import android.content.Context
import android.os.Handler
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SampleStream
import java.io.IOException
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger

internal class LocalBuffer(val seconds:Int,val controls:Controls,val flags:Int){
    @Volatile var progress=0
    @Volatile var renderedMs=0L
    @Volatile var frames=0L
    @Volatile var stacked=false
    @Volatile var book:Catalog?=null
    // stop() enqueues disable() on the playback looper. Cancelling a queue
    // interrupts its worker, but codecs are only free once renderAhead unwinds.
    private val rendering=Semaphore(1)
    fun render(block:()->Unit){
        rendering.acquire()
        try{block()}finally{rendering.release()}
    }
    fun stopForExport(player:ExoPlayer):()->Unit{
        val disabled=CountDownLatch(1)
        player.stop()
        Handler(player.playbackLooper).post{disabled.countDown()}
        return {
            if(!disabled.await(10,TimeUnit.SECONDS) || !rendering.tryAcquire(10,TimeUnit.SECONDS))
                throw ExportProblem("预渲染尚未停止，请稍后重试")
            rendering.release()
        }
    }
    fun factory(ctx:Context):RenderersFactory{
        val standard=DefaultRenderersFactory(ctx)
        return RenderersFactory{handler,video,audio,text,meta->
            standard.createRenderers(handler,video,audio,text,meta).map{
                if(it.trackType==C.TRACK_TYPE_VIDEO) BufferedRenderer(it,ctx.applicationContext,this) else it
            }.toTypedArray()
        }
    }
}

internal class Packet(val pts:Long,val bytes:ByteArray,val key:Boolean=false,val end:Boolean=false)

// Only the Media3 playback thread reads the original SampleStream. This
// preserves extractor edits, seek sync samples and VFR timestamps. The
// render worker owns both codecs and EGL. Segmentation has one private worker.
internal class RenderQueue(private val ctx:Context,val source:SampleStream,
                           val config:LocalBuffer,private val executor:ExecutorService):SampleStream {
    val input=ArrayBlockingQueue<Packet>(10)
    private val output=ConcurrentLinkedQueue<Packet>()
    private val bytes=AtomicInteger()
    private val holder=FormatHolder()
    private val scratch=DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
    private val window=RenderWindow(config.seconds)
    @Volatile var positionUs=0L
    @Volatile var format:Format?=null
    @Volatile private var latest:Long?=null
    @Volatile private var complete=false
    @Volatile private var frameCount=0L
    @Volatile private var failure:Throwable?=null
    private var sentFormat=false
    private var ended=false
    private var job:Future<*>?=null
    private var original:Format?=null
    val ready get()=!window.waiting

    @Volatile private var closed=false
    fun starved(){if(!complete)window.starved()}
    fun close(){closed=true;job?.cancel(true)}
    fun ensureActive(){
        if(closed)throw InterruptedException()
        checkExport()
    }
    fun publish(packet:Packet){
        // The byte limit is a hard failure, never a shorter silent buffer
        // or an unbounded wait for a consumer still waiting for its target.
        while((latest?:positionUs)-positionUs>=window.targetUs+250_000L){
            ensureActive()
            Thread.sleep(12)
        }
        ensureActive()
        if(bytes.addAndGet(packet.bytes.size)>32*1024*1024)throw ExportProblem("视频缓冲内存不足")
        output.add(packet)
        frameCount++
        latest=packet.pts
    }
    fun pump(position:Long){
        positionUs=position
        failure?.let{
            Log.e("Lumina","Local render buffer",it)
            throw ExoPlaybackException.createForSource(IOException("预渲染失败",it),PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
        while(!ended && input.remainingCapacity()>0){
            scratch.clear()
            when(source.readData(holder,scratch,if(original==null)SampleStream.FLAG_REQUIRE_FORMAT else 0)){
                C.RESULT_FORMAT_READ->{
                    val f=requireNotNull(holder.format)
                    if(original==null){
                        original=f
                        job=executor.submit{
                            try{
                                config.render{
                                    ensureActive()
                                    renderAhead(ctx,this,f,position)
                                }
                                complete=true
                            }catch(t:Throwable){failure=t}
                        }
                    }else if(f!=original)throw ExoPlaybackException.createForSource(
                        IOException("视频中途改变格式"),PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
                }
                C.RESULT_BUFFER_READ->{
                    ended=scratch.isEndOfStream
                    if(scratch.isEncrypted)throw ExoPlaybackException.createForSource(
                        IOException("不支持加密视频"),PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
                    scratch.flip()
                    val data=scratch.data
                    val chunk=if(ended || data==null)ByteArray(0) else ByteArray(data.remaining()).also{data.get(it)}
                    input.add(Packet(scratch.timeUs,chunk,scratch.isKeyFrame,ended))
                }
                else->break
            }
        }
        window.update(position,latest,complete)
        config.renderedMs=(latest?:position)/1000
        config.frames=frameCount
        config.progress=if(ready)100 else (100*window.aheadUs/window.targetUs).toInt().coerceIn(0,99)
    }
    override fun maybeThrowError()=source.maybeThrowError()
    override fun skipData(positionUs:Long)=0
    override fun isReady()=ready && (output.isNotEmpty() || complete)
    override fun readData(holder:FormatHolder,buffer:DecoderInputBuffer,flags:Int):Int{
        val f=format?:return C.RESULT_NOTHING_READ
        if(!sentFormat || flags and SampleStream.FLAG_REQUIRE_FORMAT!=0){
            holder.format=f
            sentFormat=true
            return C.RESULT_FORMAT_READ
        }
        if(!ready)return C.RESULT_NOTHING_READ
        val drained=complete
        val packet=output.peek()
        if(packet==null){
            if(!drained)return C.RESULT_NOTHING_READ
            buffer.setFlags(C.BUFFER_FLAG_END_OF_STREAM)
        }else{
            buffer.timeUs=packet.pts
            buffer.setFlags(if(packet.key)C.BUFFER_FLAG_KEY_FRAME else 0)
            if(flags and SampleStream.FLAG_OMIT_SAMPLE_DATA==0){
                buffer.ensureSpaceForWrite(packet.bytes.size)
                requireNotNull(buffer.data).put(packet.bytes)
            }
            if(flags and SampleStream.FLAG_PEEK==0){
                output.remove()
                bytes.addAndGet(-packet.bytes.size)
            }
        }
        return C.RESULT_BUFFER_READ
    }
}

// Media3 sees a non-ready video renderer while filling. Its normal
// buffering state stops the audio clock too, including at non-unit speeds.
private class BufferedRenderer(renderer:Renderer,private val ctx:Context,
                               private val config:LocalBuffer):ForwardingRenderer(renderer){
    private val worker=Executors.newSingleThreadExecutor()
    private var current:RenderQueue?=null
    private var offset=0L
    // BaseRenderer keeps the stream object across resetPosition. Replace
    // its contents so late packets from a cancelled seek can never escape.
    private inner class Switchable:SampleStream {
        override fun readData(h:FormatHolder,b:DecoderInputBuffer,f:Int)=current!!.readData(h,b,f)
        override fun isReady()=current!!.isReady()
        override fun maybeThrowError()=current!!.maybeThrowError()
        override fun skipData(positionUs:Long)=0
    }
    private fun bind(stream:SampleStream,offsetUs:Long):SampleStream{
        current?.close()
        offset=offsetUs
        config.progress=0
        config.renderedMs=0L
        config.frames=0L
        current=RenderQueue(ctx,stream,config,worker)
        return Switchable()
    }
    override fun enable(configuration:RendererConfiguration,formats:Array<out Format>,stream:SampleStream,
                        positionUs:Long,joining:Boolean,mayRenderStartOfStream:Boolean,startPositionUs:Long,
                        offsetUs:Long,mediaPeriodId:MediaPeriodId){
        super.enable(configuration,formats,bind(stream,offsetUs),positionUs,joining,mayRenderStartOfStream,
            startPositionUs,offsetUs,mediaPeriodId)
    }
    override fun replaceStream(formats:Array<out Format>,stream:SampleStream,startPositionUs:Long,
                               offsetUs:Long,mediaPeriodId:MediaPeriodId){
        super.replaceStream(formats,bind(stream,offsetUs),startPositionUs,offsetUs,mediaPeriodId)
    }
    override fun getStream()=current?.source
    override fun resetPosition(positionUs:Long){
        current?.let{bind(it.source,offset)}
        super.resetPosition(positionUs)
    }
    override fun render(positionUs:Long,elapsedRealtimeUs:Long){
        current?.pump((positionUs-offset).coerceAtLeast(0))
        super.render(positionUs,elapsedRealtimeUs)
    }
    override fun isReady()=current?.ready==true && super.isReady()
    override fun stop(){
        if(!super.isReady() && !super.isEnded())current?.starved()
        super.stop()
    }
    override fun disable(){
        super.disable()
        current?.close();current=null
    }
    override fun release(){
        worker.shutdownNow()
        super.release()
    }
}
