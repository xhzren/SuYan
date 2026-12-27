package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TrialSegmentationTest {
    @Test fun completeOrFallBackWithoutQueuingAndIgnoreLateResults(){
        assertEquals(listOf(1,2),TrialSegmentation.await{listOf(1,2)})
        val entered=CountDownLatch(1)
        val release=CountDownLatch(1)
        val exited=CountDownLatch(1)
        val caller=Thread{
            TrialSegmentation.await(350){
                entered.countDown()
                try{release.await(2,TimeUnit.SECONDS)}
                catch(_:InterruptedException){release.await(2,TimeUnit.SECONDS)}
                finally{exited.countDown()}
                42
            }?.let{error("late result published")}
        }
        val failure=java.util.concurrent.atomic.AtomicReference<Throwable>()
        caller.setUncaughtExceptionHandler{_,e->failure.set(e)}
        caller.start()
        try{
            assertTrue(entered.await(2,TimeUnit.SECONDS))
            caller.join(1800)
            assertFalse(caller.isAlive)
            assertNull(failure.get())
            assertNull(TrialSegmentation.await{error("must not run a second model")})
        }finally{
            release.countDown()
            assertTrue(exited.await(3,TimeUnit.SECONDS))
        }
    }
}
