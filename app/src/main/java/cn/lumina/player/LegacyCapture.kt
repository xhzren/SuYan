package cn.lumina.player

import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import java.nio.ByteBuffer
import java.util.zip.CRC32

// On Android 8/9 the compositor can stall when the same GL thread consumes
// its virtual display and resizes the mirrored SurfaceView. Always drain the
// reader on an independent thread. Only the selected pixels reach the GL queue.
internal class LegacyCapture(private val input:CaptureInput,private val ready:()->Unit,
                             private val failure:(Throwable)->Unit) {
    private val reader=ImageReader.newInstance(input.bufferW,input.bufferH,PixelFormat.RGBA_8888,3)
    val surface=reader.surface
    private val worker=HandlerThread("ProjectionReader").apply{start()}
    private val handler=Handler(worker.looper)
    private val crc=CRC32()
    private val buffers=Array(3){direct(input.videoW*input.videoH*4)}
    private var writing=0
    private var reading=-1
    private var latest=-1
    private var checksum=-1L
    private var next=0L
    @Volatile private var closed=false

    init {
        reader.setOnImageAvailableListener({source->
            if(!closed)try {
                source.acquireLatestImage()?.use {image->
                    val now=SystemClock.uptimeMillis()
                    if(now>=next){
                        next=now+33
                        val plane=image.planes[0]
                        check(plane.pixelStride==4)
                        val out=buffers[writing]
                        input.copyRows(plane.buffer,plane.rowStride,out)
                        // A change to the floating window also invalidates the
                        // display. Skip that feedback if the movie is unchanged.
                        crc.reset()
                        crc.update(out)
                        out.rewind()
                        if(crc.value!=checksum){
                            checksum=crc.value
                            synchronized(this){
                                latest=writing
                                writing=buffers.indices.first{it!=latest && it!=reading}
                            }
                            if(!closed)ready()
                        }
                    }
                }
            }catch(e:Exception){if(!closed)failure(e)}
        },handler)
    }

    // One GL consumer. The other two buffers alternate while it renders.
    @Synchronized fun take():ByteBuffer? {
        if(latest<0)return null
        reading=latest
        latest=-1
        return buffers[reading]
    }
    fun close(){
        if(closed)return
        closed=true
        handler.post{reader.close();worker.quitSafely()}
    }
}
