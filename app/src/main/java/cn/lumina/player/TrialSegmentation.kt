package cn.lumina.player

import java.util.concurrent.locks.ReentrantLock

// Already on the editor worker. Native inference can outlive cancellation,
// so wait for the previous owner to close its model before starting another.
internal object TrialSegmentation {
    private val gate=ReentrantLock(true)

    fun <T:Any> await(compute:()->T):T{
        gate.lockInterruptibly()
        try{
            val result=compute()
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            return result
        }catch(e:InterruptedException){throw e}
        catch(_:Exception){throw PhotoProblem("AI 皮肤分割失败，已保留当前参数，请重试")}
        catch(_:LinkageError){throw PhotoProblem("无法加载 AI 皮肤分割模型，已保留当前参数")}
        finally{gate.unlock()}
    }
}
