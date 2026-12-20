package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class VideoWindowTest {
    private val frame=VideoSizePx(1080,1920,1920,1080)
    private val normal=VideoWindow()

    @Test fun fitCentreAccountsForLetterboxing(){
        val crop=frame.crop(normal)
        assertEquals(1080,crop.width)
        assertEquals(608,crop.height)
        assertEquals(656,crop.top)
        assertEquals(540f,crop.line,.01f)
        assertFalse(crop.nearLine(538f,500f,30f))
        assertTrue(crop.nearLine(552f,900f,30f))
        val portrait=VideoSizePx(1920,1080,1080,1920).crop(normal)
        assertEquals(656,portrait.left)
        assertEquals(.25f,portrait.fraction(808f),.001f)
        assertEquals(0f,portrait.fraction(-500f),0f)
        assertEquals(1f,portrait.fraction(2420f),0f)
    }

    @Test fun movingPinchKeepsSourceUnderFingers(){
        val before=frame.crop(normal)
        val zoom=frame.move(normal,4f,490f,991f,390f,980f)
        val after=frame.crop(zoom)
        assertEquals(before.sourceX(490f),after.sourceX(390f),.0001f)
        assertEquals(before.sourceY(991f),after.sourceY(980f),.0001f)
        val pan=frame.crop(frame.move(zoom,1f,390f,980f,680f,855f))
        assertEquals(after.sourceX(390f),pan.sourceX(680f),.0001f)
        assertEquals(after.sourceY(980f),pan.sourceY(855f),.0001f)
        assertEquals(after.line,pan.line,0f)
    }

    @Test fun boundsAndResetAreIndependentOfDivider(){
        val start=normal.copy(split=.78f)
        val left=frame.move(start,12f,540f,960f,20000f,20000f)
        assertEquals(6f,left.zoom,0f)
        assertEquals(0f,frame.crop(left).u,.00001f)
        assertEquals(0f,frame.crop(left).v,.00001f)
        val right=frame.move(left,1f,540f,960f,-20000f,-20000f)
        val crop=frame.crop(right)
        assertEquals(1f,crop.u+crop.du,.00001f)
        assertEquals(1f,crop.v+crop.dv,.00001f)
        assertEquals(start,right.reset())
        assertEquals(start,frame.move(right,.01f,108f,281f,400f,600f))
        assertEquals(start,frame.move(start,Float.NaN,12f,12f,15f,15f))
    }

    @Test fun changingLayoutAndOrientationKeepCropValid(){
        var state=normal
        val sizes=listOf(frame,VideoSizePx(880,1911,720,1280),VideoSizePx(1920,1080,720,1280))
        repeat(120){i->
            val size=sizes[i%3]
            state=size.move(state,if(i%2==0)2f else .65f,50f,70f,i*21f,i*15f)
            val a=size.crop(state)
            assertTrue(a.u>=0f && a.v>=0f && a.u+a.du<=1.00001f && a.v+a.dv<=1.00001f)
            assertTrue(a.left>=0 && a.top>=0 && a.left+a.width<=size.w && a.top+a.height<=size.h)
        }
    }
}
