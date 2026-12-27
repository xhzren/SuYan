package cn.lumina.player

import java.util.concurrent.*

// A native inference can outlive cancellation. Never enqueue another model
// behind it or let it publish a late mask into the middle of a comparison.
internal object TrialSegmentation {
    private val worker=ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,SynchronousQueue()){job->
        Thread(job,"PlanSkin").apply{isDaemon=true;priority=Thread.MIN_PRIORITY}
    }

    fun <T> await(timeoutMs:Long=6500,compute:()->T):T?{
        val task=try{worker.submit(Callable{compute()})}
            catch(_:RejectedExecutionException){return null}
        try{
            return task.get(timeoutMs,TimeUnit.MILLISECONDS)
        }catch(_:TimeoutException){
            return null
        }catch(e:ExecutionException){
            val cause=e.cause
            if(cause is Error)throw cause
            return null
        }finally{
            task.cancel(true)
        }
    }
}
