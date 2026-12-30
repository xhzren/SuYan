package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class OverlayBoundsTest {
    private val safe=Box(0,60,1080,2100)
    private fun dock(b:Box)=safe.dock(b,24,550,290)

    @Test fun portraitVideoCanUseEitherEnd(){
        val top=Box(20,70,1040,970)
        val bottom=Box(20,1160,1040,970)
        assertEquals(top.bottom+24,dock(top)!!.y)
        assertEquals(bottom.y-24,dock(bottom)!!.bottom)
        assertNull(dock(safe))
        assertNull(dock(Box(20,0,800,30)))
    }

    @Test fun fullBleedVideoMayStartBehindSystemBars(){
        for(source in listOf(Box(0,0,1080,810),Box(0,1400,1080,900))){
            val room=dock(source)!!
            assertTrue(room.inside(safe))
            assertFalse(room.overlaps(source))
        }
    }

    @Test fun landscapeVideoLeavesSideSpace(){
        val bounds=Box(40,12,2280,1040)
        val left=Box(40,50,1300,950)
        val right=Box(1020,50,1300,950)
        assertEquals(left.right+10,bounds.dock(left,10,420,200)!!.x)
        assertEquals(right.x-10,bounds.dock(right,10,420,200)!!.right)
    }

    @Test fun draggingOrExpandingNeverPlacesPreviewOverInput(){
        var cases=0
        for(x in 0..850 step 85)for(y in 60..1800 step 60){
            val source=Box(x,y,220,320)
            val room=dock(source)?:continue
            for(a in -500..2000 step 250){
                val frame=room.place(640,880,a,1800-a)
                assertTrue(frame.inside(safe))
                assertTrue(frame.inside(room))
                assertFalse(frame.overlaps(source))
                cases++
            }
        }
        assertTrue(cases>1000)
    }

    @Test fun legacyScaledCropUsesAbsoluteDevicePixels(){
        val target=CaptureInput(1080,2400,Box(270,300,540,1200),legacy=true)
        assertEquals(648,target.bufferW)
        assertEquals(1440,target.bufferH)
        assertEquals(324,target.videoW)
        assertEquals(720,target.videoH)
        assertEquals(.25f,target.u,0f)
        assertEquals(.125f,target.v,0f)
        assertEquals(.5f,target.du,0f)
        assertEquals(.5f,target.dv,0f)
    }

    @Test fun legacyWholeTaskFitsWithoutStretchingOrUpscaling(){
        val a=CaptureInput(1920,1080,legacy=true)
        assertEquals(1440,a.videoW)
        assertEquals(810,a.videoH)
        assertEquals(0f,a.u,0f)
        assertEquals(1f,a.dv,0f)
        val b=CaptureInput(544,768)
        assertEquals(544,b.bufferW)
        assertEquals(768,b.bufferH)
    }

    @Test fun legacyRowsSkipPaddingAndRespectOffset(){
        val input=CaptureInput(6,5,Box(2,2,3,2))
        val source=java.nio.ByteBuffer.allocate(1+32*4+24)
        for(i in 0 until source.capacity())source.put(i,i.toByte())
        source.position(1)
        val dst=java.nio.ByteBuffer.allocate(24)
        input.copyRows(source,32,dst)
        assertEquals(24,dst.remaining())
        assertArrayEquals(ByteArray(24){(73+it/12*32+it%12).toByte()},dst.array())
    }

    @Test fun legacyScaledRightBottomIsInsideTheBuffer(){
        val input=CaptureInput(1080,2400,Box(981,2311,99,89),legacy=true)
        val source=java.nio.ByteBuffer.allocate(input.bufferW*input.bufferH*4)
        source.put(source.capacity()-1,37)
        val dst=java.nio.ByteBuffer.allocate(input.videoW*input.videoH*4)
        input.copyRows(source,input.bufferW*4,dst)
        assertEquals(37,dst.get(dst.limit()-1).toInt())
    }

    private fun guide(width:Int=60,change:(Int)->Int):Guide {
        val src=java.nio.ByteBuffer.allocate(width*60*4)
        for(i in 0 until width*60)src.put(4*i+1,change(i).toByte())
        return Guide.from(src,width,60)
    }

    @Test fun tinySparseCodecChangesDoNotAgeStillFaces(){
        val a=guide{127}
        val b=guide{if(it==61 || it==64)129 else 127}
        assertTrue(a.sameStill(b))
        assertTrue(b.sameStill(a))
        assertFalse(a.sameStill(guide{if(it==61)131 else 127}))
    }

    @Test fun sceneMotionAndSizeChangesKeepNormalExpiry(){
        val a=guide{127}
        assertFalse(a.sameStill(guide{128}))
        assertFalse(a.sameStill(guide(63){127}))
        assertFalse(a.sameStill(guide{if(it%60 in 10..25)129 else 127}))
        assertFalse(guide{255}.sameStill(guide{if(it==61)0 else 255}))
    }

    @Test fun invalidRegionsAreRejected(){
        for(box in listOf(Box(1,0,480,800),Box(0,0,0,540),Box(-1,0,50,50),Box(0,0,480,801))){
            assertThrows(IllegalArgumentException::class.java){CaptureInput(480,800,box)}
        }
    }
}
