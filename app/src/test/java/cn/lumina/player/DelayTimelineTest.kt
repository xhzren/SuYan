package cn.lumina.player

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class DelayTimelineTest {
    private fun stamp(clock:Long,source:Long=clock,shot:Int=1)=CaptureStamp(clock,source,shot,null)

    @Test fun protectionIsOptInForCaptureAndUsesSeparateKeys(){
        assertNotEquals(ROLE_CAPTURE,OVERLAY_CAPTURE)
        assertEquals(android.view.WindowManager.LayoutParams.FLAG_SECURE,protectionFlags(false))
        assertEquals(0,protectionFlags(true))
    }

    @Test fun independentSettingsRespectOriginalTimingAndBounds(){
        assertEquals(5,Sharing.entries.map{it.delayKey}.distinct().size)
        for(mode in Sharing.entries){
            assertEquals(if(mode.inPlace)-1 else 0,mode.defaultDelay)
            assertEquals(mode.defaultDelay,mode.validDelay(2001))
            assertEquals(mode.defaultDelay,mode.validDelay(-2))
            for(ms in listOf(0,1,33,100,200,500,1000,1501,2000))assertEquals(ms,mode.validDelay(ms))
        }
    }

    @Test fun oneSecondUsesArrivalTimeAndDrainsTheFinalPausedFrame(){
        val queue=DelayTimeline(BufferBudget(1080,2400,1000,128))
        val first=stamp(5000,0)
        val second=stamp(5045,90,2)
        queue.push(first);queue.push(second)
        assertEquals(6000L,queue.next)
        assertNull(queue.take(5999))
        assertEquals(first,queue.take(6000)!!.stamp)
        assertNull(queue.take(6044))
        assertEquals(second,queue.take(6045)!!.stamp)
        assertNull(queue.next)
        assertNull(queue.take(9000))
    }

    @Test fun deadlineSkipsOverdueFramesWithoutReplayingThem(){
        val q=DelayTimeline(BufferBudget(720,405,2000,48))
        repeat(45){q.push(stamp(it*42L))}
        assertEquals(420L,q.take(2430)!!.stamp.clock)
        assertNull(q.take(2431))
        assertEquals(1848L,q.take(5000)!!.stamp.clock)
        assertEquals(0,q.size)
    }

    @Test fun lowMemoryCoalescesFramesButRetainsDurationAndLastImage(){
        for(ms in listOf(1,33,200,500,1000,1999,2000))for(budget in listOf(40,64,128)){
            val plan=BufferBudget(1440,3200,ms,budget)
            assertTrue(plan.bytes*plan.capacity<=budget*1048576L)
            val q=DelayTimeline(plan)
            val slots=arrayOfNulls<CaptureStamp>(plan.capacity)
            var last=-1L
            for(t in 0L..10000L step 17){
                q.take(t)?.let{
                    assertEquals(slots[it.slot],it.stamp)
                    assertTrue(t-it.stamp.clock>=ms && it.stamp.clock>last)
                    last=it.stamp.clock
                }
                val frame=stamp(t)
                slots[q.push(frame)]=frame
                assertTrue(q.size<=plan.capacity)
            }
            assertEquals(9996L,q.take(13000)!!.stamp.clock)
        }
    }

    @Test fun yuvBudgetIncludesOddEdges(){
        val plan=BufferBudget(721,405,1000,128)
        assertEquals(721L*405+361L*203*2,plan.bytes)
        assertEquals(33,plan.interval)
        assertTrue(BufferBudget(1080,2400,1000,128).capacity*3888000L<128*1048576L)
    }

    @Test fun lateAnalysisIsBoundToTheRightGenerationShotAndIdentity(){
        val h=DelayAnalysis()
        val other=DelayAnalysis()
        val token=Any()
        fun mask(ms:Long)=SkinMatte(token,ms,ByteBuffer.allocate(1))
        for(i in 0..61){
            val t=i*33L
            h.add(Sample(if(i<40)1 else 2,t,emptyList()))
            h.add(mask(t))
        }
        assertEquals(33L,h.sample(1,34)!!.time)
        assertNull(h.sample(2,34))
        assertNull(other.sample(1,34))
        assertEquals(33L,h.skin(token,34)!!.time)
        assertNull(h.skin(Any(),34))
        assertNull(h.skin(token,3000))
        assertNull(other.skin(token,34))
    }
}
