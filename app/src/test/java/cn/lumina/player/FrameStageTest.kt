package cn.lumina.player

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class FrameStageTest {
    @Test fun reservesCpuForDecodeAndBoundsInference(){
        assertEquals(listOf(1,1,1,2,3,4,4,4),listOf(0,1,2,3,4,5,8,64).map(::bufferThreads))
    }

    @Test fun nextDetectionCanRunButCannotOverwritePendingFrame(){
        val caller=Thread.currentThread()
        val started=CountDownLatch(1)
        val detected=CountDownLatch(1)
        val output=mutableListOf<Long>()
        FrameStage<Long>{}.use{stage->
            stage.finish()
            stage.start({
                assertNotSame(caller,Thread.currentThread())
                started.countDown()
                assertTrue(detected.await(5,TimeUnit.SECONDS))
                637_332L
            }){
                assertSame(caller,Thread.currentThread())
                output.add(it)
            }
            assertTrue(started.await(5,TimeUnit.SECONDS))
            assertTrue(output.isEmpty())
            assertThrows(IllegalStateException::class.java){stage.start({9L}){}}
            detected.countDown()
            stage.finish()
            stage.start({650_003L}){output.add(it)}
            assertEquals(listOf(637_332L),output)
            stage.finish()
            stage.finish()
            assertEquals(listOf(637_332L,650_003L),output)
        }
    }

    @Test fun failureNeverPublishesFallback(){
        val failure=IllegalArgumentException("model")
        FrameStage<Int>{}.use{stage->
            stage.start({throw failure}){fail("published failed frame")}
            assertSame(failure,assertThrows(IllegalArgumentException::class.java){stage.finish()})
        }
    }

    @Test fun seekDiscardsOldFrameAndReleasesOnInferenceThread(){
        val started=CountDownLatch(1)
        val released=CountDownLatch(1)
        val blocked=CountDownLatch(1)
        var owner:Thread?=null
        var cleanup:Thread?=null
        var published=false
        val stage=FrameStage<Int>{cleanup=Thread.currentThread();released.countDown()}
        stage.start({
            owner=Thread.currentThread()
            started.countDown()
            blocked.await(5,TimeUnit.SECONDS)
            42
        }){published=true}
        assertTrue(started.await(5,TimeUnit.SECONDS))
        stage.close()
        stage.finish()
        assertTrue(released.await(5,TimeUnit.SECONDS))
        assertSame(owner,cleanup)
        assertFalse(published)
    }
}
