package cn.lumina.player

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class LivePolicyTest {
    private val screen=Box(0,0,1440,3200)
    private val safe=Box(0,92,1440,3048)
    @Test fun stableModesAreSingleAppOnly(){
        assertEquals(setOf(Sharing.IN_PLACE,Sharing.ROOT_PRIORITY),Sharing.entries.filter{it.inPlace}.toSet())
        assertTrue(Sharing.entries.filter{it.inPlace}.all{it.appOnly && !it.framed})
    }
    @Test fun nativeK70CaptureBeforeCropping(){
        val roi=Box(0,900,1440,810)
        val input=CaptureInput(1440,3200,roi,true)
        assertEquals(1440,input.bufferW)
        assertEquals(3200,input.bufferH)
        assertEquals(1440,input.videoW)
        assertEquals(810,input.videoH)
        assertEquals(3200,CaptureInput(3200,1440,highResolution=true).videoW)
        assertEquals(1080,CaptureInput(1080,2400,highResolution=true).videoW)
    }
    @Test fun limitLargeTasksWithoutStretch(){
        for((w,h) in listOf(4600 to 3900,6500 to 2700,3200 to 1440,512 to 512)){
            val input=CaptureInput(w,h,highResolution=true)
            assertTrue(input.bufferW*input.bufferH<=4612000)
            assertTrue(max(input.bufferW,input.bufferH)<=3200)
            assertTrue(input.bufferW<=w && input.bufferH<=h)
            assertEquals(w.toDouble()/h,input.bufferW.toDouble()/input.bufferH,.002)
        }
    }
    @Test fun unambiguousOverlayOffsetsOnly(){
        assertEquals(screen,taskBounds(screen,safe,1440,3200))
        assertEquals(safe,taskBounds(screen,safe,1440,3048))
        assertEquals(Box(0,92,1440,3108),taskBounds(screen,safe,1440,3108))
        assertEquals(Box(0,0,1440,3140),taskBounds(screen,safe,1440,3140))
        assertNull(taskBounds(screen,safe,1440,1600))
        assertNull(taskBounds(screen,Box(0,80,1440,3040),1440,3120))
        assertNull(taskBounds(screen,safe,3200,1440))
        assertEquals(Box(100,0,3010,1440),taskBounds(Box(0,0,3200,1440),Box(100,0,3010,1440),3010,1440))
    }
    @Test fun fullApplicationPixelsAreNeverCroppedOrScaled(){
        for((w,h) in listOf(1440 to 3200, 3200 to 1440, 2160 to 3840, 3901 to 4601, 721 to 1601)){
            val src=CaptureInput(w,h,fullApp=true)
            assertEquals(w,src.bufferW)
            assertEquals(h,src.bufferH)
            assertEquals(w,src.videoW)
            assertEquals(h,src.videoH)
            assertEquals(listOf(0f,0f,1f,1f),listOf(src.u,src.v,src.du,src.dv))
            val dst=VideoWindow().fit(w,h,src.videoW,src.videoH)
            assertEquals(Crop(0,0,w,h,0f,0f,1f,1f,.5f),dst)
        }
        assertThrows(IllegalArgumentException::class.java){
            CaptureInput(800,1200,Box(0,0,700,1000),fullApp=true)
        }
    }
    @Test fun rateUsesElapsedTimeAndExpires(){
        val rate=SampleRate()
        assertNull(rate.fps(0))
        repeat(61){rate.frame(it*1000L/60)}
        assertEquals(60,rate.fps(1001))
        assertEquals(0,rate.fps(2100))
        repeat(31){rate.frame(2200+it*1000L/30)}
        assertEquals(30,rate.fps(3200))
        rate.reset()
        assertNull(rate.fps(3300))
    }
    @Test fun sharedPlaybackStaysOneFrameBehindRegardlessOfInference(){
        val q=FrameTimeline()
        val player=FrameTimeline()
        var latest:Sample?=null
        var previous:Sample?=null
        assertEquals(33L,FrameTimeline.SAMPLE_MS)
        for(ms in listOf(0L,33L,68L,139L,174L,242L)){
            val stamp=(1000+ms)*1_000_000L
            assertTrue(q.append(stamp,ms,true))
            player.append(stamp,ms,true)
            if(ms!=68L && ms!=174L){
                previous=latest
                latest=Sample(1,ms,emptyList())
            }
            val data=Results(latest!!,previous).forFrame(1,q.target)
            assertTrue(data==null || data.time<=q.target)
            assertEquals(player.target,q.target)
            assertEquals(player.usePrevious,q.usePrevious)
            assertFalse(q.captureIdle(ms+20))
            assertFalse(q.append(stamp,ms+21,true))
            assertEquals(player.target,q.target)
        }
    }

    @Test fun idleDrainsLastImageOnceAndResumeKeepsOrder(){
        val q=FrameTimeline()
        assertFalse(q.captureIdle(4000))
        q.append(1000000,0,true)
        q.append(34000000,33,true)
        assertTrue(q.usePrevious)
        assertFalse(q.captureIdle(33+FrameTimeline.IDLE_MS-1))
        assertTrue(q.captureIdle(33+FrameTimeline.IDLE_MS))
        q.drain()
        assertFalse(q.usePrevious)
        assertEquals(33L,q.target)
        q.append(1200000000,1180,true)
        assertFalse(q.captureIdle(1190))
        assertEquals(33L,q.target)
        q.append(1233000000,1213,true)
        assertTrue(q.target>33)
        q.reset()
        assertFalse(q.captureIdle(4000))
        assertEquals(-1L,q.target)
        assertFalse(q.usePrevious)
    }

    @Test fun sameFrameIsSelectedOnBothSidesOfAnEmptyResult(){
        val q=FrameTimeline()
        val seen=Sample(5,0,listOf(FloatArray(956)))
        val empty=Sample(5,33,emptyList())
        q.append(1000000,0,true)
        q.append(34000000,33,true)
        assertSame(seen,Results(empty,seen).forFrame(5,q.target))
        q.append(67000000,66,true)
        assertTrue(q.usePrevious)
        assertEquals(33L,q.target)
        assertSame(empty,Results(seen.copy(time=66),empty).forFrame(5,q.target))
        assertNull(Results(empty,seen).forFrame(6,q.target))
    }

    @Test fun sharedAnalysisDeadlineNeverMovesOnARepaint(){
        val q=FrameTimeline()
        assertEquals(0L,q.remainingAnalysisMs(1000))
        q.append(1_000_000L,1000,true)
        assertEquals(52L,q.remainingAnalysisMs(1033))
        assertFalse(q.append(1_000_000L,1066,true))
        assertEquals(19L,q.remainingAnalysisMs(1066))
        assertEquals(0L,q.remainingAnalysisMs(1085))
        assertFalse(q.captureIdle(1085))
        assertEquals(0L,q.remainingAnalysisMs(1100))
        q.reset()
        assertEquals(0L,q.remainingAnalysisMs(1101))
    }
}
