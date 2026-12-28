package cn.lumina.player

import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

// One outstanding segmentation, owned by the render thread. Only the
// computation runs on the worker. Drawing, swapping EGL and publishing
// timestamps must all stay on the caller, even for the last frame.
internal class FrameStage<T>(private val release:()->Unit):AutoCloseable {
    private val worker=Executors.newSingleThreadExecutor { r->Thread(r,"BufferedSkin") }
    private class Pending<T>(val result:Future<T>,val draw:(T)->Unit)
    private var pending:Pending<T>?=null

    fun start(compute:()->T,draw:(T)->Unit){
        check(pending==null)
        pending=Pending(worker.submit<T>{compute()},draw)
    }

    fun finish(){
        val next=pending?:return
        val result=try{next.result.get()}catch(e:ExecutionException){throw e.cause?:e}
        pending=null
        next.draw(result)
    }

    override fun close(){
        pending?.result?.cancel(true)
        pending=null
        // A native invoke may still be running after cancellation. Release
        // its interpreter on the same thread, after it actually returns.
        worker.execute(release)
        worker.shutdown()
    }
}

internal fun bufferThreads(cores:Int)=(cores.coerceIn(2,5)-1)
