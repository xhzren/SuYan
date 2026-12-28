package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class ComparisonTest {
    private val look=Look()
    @Test fun cycleAndHoldNeverStartInterpolationOnPairedFrames(){
        var c=Controls(look,motion=true)
        repeat(3){
            for(mode in listOf(Comparison.DUAL,Comparison.AXIS,Comparison.OFF)){
                c=c.copy(comparison=c.mode.next())
                assertEquals(mode,c.mode)
                assertEquals(mode==Comparison.OFF,c.interpolate)
                val held=c.copy(original=true)
                assertFalse(held.interpolate)
                assertEquals(Comparison.OFF,held.mode)
                assertEquals(mode,held.copy(original=false).mode)
                assertEquals(Comparison.OFF,c.copy(on=false).mode)
            }
        }
    }

    @Test fun exportKeepsFullFramesAndBothPanesSharePinchFocus(){
        for((w,h) in listOf(1080 to 1920,1920 to 1080,357 to 617)){
            for((x,y) in listOf(1920 to 1080,1080 to 1920,480 to 480)){
                val size=VideoSizePx(w,h,x,y,true)
                val first=size.crop(VideoWindow(),export=true)
                val next=size.crop(VideoWindow(),true,export=true)
                assertEquals(first.width,next.width)
                assertEquals(first.height,next.height)
                assertEquals(1f,next.du,.0001f)
                assertEquals(1f,next.dv,.0001f)
                assertTrue(next.left+next.width<=w && next.top+next.height<=h)
                if(x>y)assertEquals(first.top+first.height,next.top)
                else assertEquals(first.left+first.width,next.left)
                if(!size.stacked){
                    assertEquals(first,size.crop(VideoWindow()))
                    assertEquals(next,size.crop(VideoWindow(),true))
                }
                fun pinch(crop:Crop):VideoWindow {
                    val px=crop.left+crop.width*.42f
                    val py=crop.top+crop.height*.4f
                    return size.move(VideoWindow(),3f,px,py,px,py)
                }
                val a=pinch(size.crop(VideoWindow()))
                val b=pinch(size.crop(VideoWindow(),true))
                assertEquals(a.cx,b.cx,.0001f)
                assertEquals(a.cy,b.cy,.0001f)
            }
        }
    }

    @Test fun stackedPlaybackTilesTheEntireSurfaceWithOneSharedCrop(){
        for((w,h) in listOf(1080 to 2400,2400 to 1080,1440 to 3200,357 to 617,801 to 321,1080 to 880)){
            for((x,y) in listOf(1920 to 1080,2560 to 1080,640 to 480)){
                val size=VideoSizePx(w,h,x,y,true)
                for(z in listOf(1f,1.5f,6f)){
                    val top=size.crop(VideoWindow(zoom=z))
                    val bottom=size.crop(VideoWindow(zoom=z),true)
                    assertEquals(0,top.top)
                    assertEquals(0,top.left)
                    assertEquals(w,top.width)
                    assertEquals(h/2,top.height)
                    assertEquals(top.copy(top=h/2,height=h-h/2),bottom)
                    assertEquals(.5f,top.u+top.du/2,.00001f)
                    assertEquals(.5f,top.v+top.dv/2,.00001f)
                    // Equal sampling scale along both axes keeps faces in proportion.
                    assertEquals(x*top.du/top.width,y*top.dv/top.height,.00001f)
                }
            }
        }
    }

    @Test fun stackedDragAtBaseZoomReachesBothEdgesWithoutLosingTheDivider(){
        val start=VideoWindow(split=.31f)
        for((w,h) in listOf(1080 to 2400,2400 to 1080)){
            val size=VideoSizePx(w,h,1920,1080,true)
            val base=size.crop(start)
            if(w<h)assertEquals(.50625f,base.du,.00001f)
            else assertEquals(.4f,base.dv,.00001f)
            val first=size.move(start,1f,w*.5f,h*.25f,20000f,20000f)
            val last=size.move(first,1f,w*.5f,h*.75f,-20000f,-20000f)
            assertFalse(first.enlarged)
            assertTrue(first.canReset)
            assertEquals(0f,size.crop(first).u,.00001f)
            assertEquals(0f,size.crop(first).v,.00001f)
            val bottom=size.crop(last,true)
            assertEquals(1f,bottom.u+bottom.du,.00001f)
            assertEquals(1f,bottom.v+bottom.dv,.00001f)
            assertEquals(size.crop(last).copy(top=h/2),bottom)
            assertEquals(start,last.reset())
            assertFalse(last.reset().canReset)
            val single=size.copy(dual=false)
            assertEquals(single.crop(start),single.crop(last))
        }
    }

    @Test fun pinchOnLowerPanePreservesTheSourcePointAndStaysInBounds(){
        val size=VideoSizePx(1080,2399,1920,1080,true)
        val state=VideoWindow(split=.8f)
        val before=size.crop(state,true)
        val zoom=size.move(state,2f,500f,1620f,540f,1660f)
        val after=size.crop(zoom,true)
        assertEquals(before.sourceX(500f),after.sourceX(540f),.00001f)
        assertEquals(before.sourceY(1620f),after.sourceY(1660f),.00001f)
        assertEquals(.8f,after.split,0f)
        assertEquals(2399,after.top+after.height)
        assertEquals(zoom.reset(),state)
    }

    @Test fun exportRemembersLookAndAxisButNeverHeldOriginalOrMotion(){
        val book=Catalog()
        val c=Controls(look,true,Comparison.AXIS,true,true,37)
        val plan=ExportPlan(ExportMode.AXIS,c,.83f,31,book)
        assertSame(book,plan.book)
        assertEquals(37,plan.controls.amount)
        assertEquals(c.effective,plan.controls.effective)
        assertEquals(.83f,plan.window.split,0f)
        assertEquals(Comparison.AXIS,plan.controls.mode)
        assertFalse(plan.controls.motion)
        assertFalse(plan.controls.original)
        assertEquals(ExportMode.DUAL,ExportMode.current(c.copy(original=false,comparison=Comparison.DUAL)))
        assertEquals(ExportMode.ORIGINAL,ExportMode.current(c.copy(amount=0)))
        assertFalse(ExportPlan(ExportMode.BEAUTY,c,.5f,31,book).controls.compare)
    }

    @Test fun rotationAlignmentAndLimitsApplyToWholeMovie(){
        val plan=ExportPlan(ExportMode.DUAL,Controls(look),.5f,0,Catalog())
        assertEquals(VideoSizePx(640,720,640,360,true),plan.layout(640,360,0,2,2){_,_->true})
        assertEquals(VideoSizePx(720,640,360,640,true),plan.layout(640,360,90,2,2){_,_->true})
        val capped=plan.layout(3840,2160,270,16,16){w,h->w<=1280 && h<=720}
        assertTrue(capped.w<=1280 && capped.h<=720)
        assertEquals(0,capped.w%16)
        assertEquals(0,capped.h%16)
        assertEquals(1080,capped.movieW)
        assertEquals(1920,capped.movieH)
        assertThrows(ExportProblem::class.java){plan.layout(1920,1080,0,2,2){_,_->false}}
    }

    @Test fun copyKeepsEveryByteWithAndWithoutProviderLength(){
        val data=ByteArray(673215){(it*37).toByte()}
        for(length in listOf(-1L,data.size.toLong())){
            val progress=mutableListOf<Int>()
            val out=ByteArrayOutputStream()
            copyExport(data.inputStream(),out,length){progress.add(it)}
            assertArrayEquals(data,out.toByteArray())
            assertEquals(100,progress.last())
            assertTrue(progress.zipWithNext().all{(a,b)->b>a})
        }
    }

    @Test fun emptyOrTruncatedCopyCannotReportSuccess(){
        for(length in listOf(-1L,0L,20L)){
            val data=ByteArray(if(length>0)10 else 0)
            assertThrows(ExportProblem::class.java){
                copyExport(data.inputStream(),ByteArrayOutputStream(),length){assertTrue(it<100)}
            }
        }
    }

    @Test fun cancellationStopsCopyBeforeTheNextChunk(){
        val bytes=ByteArray(600000)
        val out=ByteArrayOutputStream()
        try{
            assertThrows(InterruptedException::class.java){
                copyExport(bytes.inputStream(),out,bytes.size.toLong()){Thread.currentThread().interrupt()}
            }
            assertTrue(out.size() in 1 until bytes.size)
        }finally{Thread.interrupted()}
    }
}
