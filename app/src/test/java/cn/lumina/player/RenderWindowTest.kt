package cn.lumina.player

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class RenderWindowTest {
    @Test fun independentLocalSetting(){
        assertTrue(Sharing.entries.none{it.delayKey==LOCAL_BUFFER})
        for(value in 0..10)assertEquals(value,bufferSeconds(value))
        for(value in listOf(-1,11,Int.MAX_VALUE))assertEquals(0,bufferSeconds(value))
    }

    @Test fun firstFrameAtZeroIsVisibleInProgress(){
        assertTrue(bufferStatus(5,0,0).contains("首帧"))
        assertTrue(bufferStatus(5,0,1).contains("已完成 1 帧"))
        assertTrue(bufferStatus(5,43,47).contains("43%"))
        assertTrue(bufferStatus(5,100,2).contains("准备播放"))
    }

    @Test fun fiveSecondsCountsCompletedMediaTimeFromSeek(){
        val w=RenderWindow(5)
        val start=41_345_000L
        assertFalse(w.update(start,null,false))
        for(delta in listOf(0L,16_667L,50_000L,4_999_999L))
            assertFalse(w.update(start,start+delta,false))
        assertTrue(w.update(start,start+5_000_000L,false))
        assertEquals(5_000_000L,w.aheadUs)
    }

    @Test fun starvationStopsAndRefillsWithHysteresis(){
        val w=RenderWindow(2)
        assertTrue(w.update(0,2_000_000,false))
        assertTrue(w.update(1_880_000,2_000_000,false))
        assertFalse(w.update(1_950_000,2_000_000,false))
        assertFalse(w.update(1_950_000,3_000_000,false))
        assertTrue(w.update(1_950_000,3_950_000,false))
    }

    @Test fun lowFrameRateDecoderCanStarveBeforeWatermark(){
        val w=RenderWindow(5)
        assertTrue(w.update(0,5_000_000,false))
        w.starved()
        assertFalse(w.update(4_333_333,5_333_333,false))
        assertFalse(w.update(4_333_333,6_666_666,false))
        assertTrue(w.update(4_333_333,6_666_666,true))
    }

    @Test fun finalDrainUnlocksShortMovieAndSingleFrame(){
        for(seconds in 1..10){
            val w=RenderWindow(seconds)
            assertFalse(w.update(0,0,false))
            assertTrue(w.update(0,0,true))
            assertTrue(w.update(500_000,0,true))
            assertEquals(0L,w.aheadUs)
        }
    }

    @Test fun exactMasksCannotUsePriorOrFuture(){
        val matte=SkinMatte(Any(),597,ByteBuffer.allocate(1))
        assertSame(matte,matte.forRender(597,true))
        assertNull(matte.forRender(763,true))
        assertNull(matte.forRender(596,true))
        assertSame(matte,matte.forRender(763,false))
        assertNull(null.forRender(597,true))
    }

    @Test fun onePacketContainsTwoFullViewsWithoutLetterboxing(){
        for((width,height) in listOf(638 to 1166,1920 to 1080,720 to 720,2160 to 3840)){
            val s=packedLayout(width,height,16,16){w,h->w<=1920 && h<=1920}
            assertEquals(width>height,s.stacked)
            assertEquals(0,s.w%16)
            assertEquals(0,s.h%16)
            val first=s.crop(VideoWindow(),export=true)
            val other=s.crop(VideoWindow(),second=true,export=true)
            assertEquals(0,first.left)
            assertEquals(0,first.top)
            assertEquals(s.h,other.top+other.height)
            assertEquals(s.w,other.left+other.width)
            assertEquals(s.movieW,first.width)
            assertEquals(s.movieH,first.height)
        }
    }
}
