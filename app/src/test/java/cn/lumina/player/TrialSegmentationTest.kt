package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.*

class TrialSegmentationTest {
    @Test fun slowBatchAndWaitingCallerBothFinishWithoutFallback(){
        val pool=Executors.newFixedThreadPool(2)
        val entered=CountDownLatch(1)
        val release=CountDownLatch(1)
        try{
            val first=pool.submit<Int>{TrialSegmentation.await{
                entered.countDown()
                check(release.await(15,TimeUnit.SECONDS))
                42
            }}
            assertTrue(entered.await(2,TimeUnit.SECONDS))
            val next=pool.submit<Int>{TrialSegmentation.await{43}}
            // Exceed the retired 6.5 second deadline, then release the model.
            assertThrows(TimeoutException::class.java){first.get(6800,TimeUnit.MILLISECONDS)}
            assertFalse(next.isDone)
            release.countDown()
            assertEquals(42,first.get(2,TimeUnit.SECONDS))
            assertEquals(43,next.get(2,TimeUnit.SECONDS))
        }finally{release.countDown();pool.shutdownNow()}
    }

    @Test fun cancellationDiscardsLateMasksAndReleasesGate(){
        try{
            assertThrows(InterruptedException::class.java){
                TrialSegmentation.await{Thread.currentThread().interrupt();42}
            }
        }finally{Thread.interrupted()}
        assertEquals(7,TrialSegmentation.await{7})
    }

    @Test fun failureStopsTheBatchAndRetryCanSucceed(){
        val error=assertThrows(PhotoProblem::class.java){
            TrialSegmentation.await<Int>{error("inference failed")}
        }
        assertTrue(error.message!!.contains("保留当前参数"))
        assertEquals(listOf(1,2),TrialSegmentation.await{listOf(1,2)})
    }
}
