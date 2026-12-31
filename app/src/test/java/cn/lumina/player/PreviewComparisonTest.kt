package cn.lumina.player

import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class PreviewComparisonTest {
    private val portrait=CaptureInput(1080,2400)
    private val wide=CaptureInput(1080,2400,Box(0,240,1080,608))

    @Test fun sameCycleAsPlayerWithTouchBlockedUntilExplicitExit(){
        val off=Controls(Look(),on=false,amount=37)
        val pair=off.nextComparison()
        val axis=pair.nextComparison()
        val beauty=axis.nextComparison()
        assertEquals(Comparison.DUAL,pair.mode)
        assertEquals(Comparison.AXIS,axis.mode)
        assertEquals(off.copy(on=true),beauty)
        assertTrue(beauty.allowsPreviewTouch)
        for(c in listOf(pair,axis)){
            assertTrue(c.on)
            assertFalse(c.allowsPreviewTouch)
            assertFalse(c.copy(original=true).allowsPreviewTouch)
            assertFalse(c.copy(amount=0).allowsPreviewTouch)
            assertEquals(off,c.toggleBeauty())
            assertEquals(beauty,c.toggleBeauty().toggleBeauty())
        }
    }

    @Test fun previewUsesTheSelectedRegionAndReservesEditorHeight(){
        val size=wide.previewSize(301,490,300,Comparison.DUAL)
        assertEquals(VideoSizePx(301,190,1080,608,true),size)
        val top=size.crop(VideoWindow())
        val bottom=size.crop(VideoWindow(),true)
        assertTrue(size.stacked)
        assertEquals(0,top.top)
        assertEquals(top.height,bottom.top)
        assertEquals(190,bottom.top+bottom.height)
        val phone=portrait.previewSize(301,490,0,Comparison.DUAL)
        val a=phone.crop(VideoWindow())
        val b=phone.crop(VideoWindow(),true)
        assertFalse(phone.stacked)
        assertEquals(a.left+a.width,b.left)
        assertEquals(a.u,b.u,0f)
        assertEquals(a.v,b.v,0f)
        assertEquals(1f,a.du,0f)
        assertEquals(1f,a.dv,0f)
    }

    @Test fun dividerHitAreaFollowsTheImageNotTheWindowOrPanel(){
        val state=VideoWindow(split=.25f)
        val mode=Comparison.AXIS
        val size=portrait.previewSize(420,660,260,mode)
        val crop=size.crop(state)
        assertTrue(crop.left>0)
        assertNull(size.previewDrag(mode,state,crop.line,500f,24f))
        assertNull(size.previewDrag(mode,state,crop.line+25,160f,24f))
        val drag=size.previewDrag(mode,state,crop.line+12f,160f,24f)!!
        assertEquals(.25f,drag(crop.line+12f,165f).split,.00001f)
        assertEquals(.50f,drag(crop.left+crop.width*.50f+12f,165f).split,.00001f)
        assertEquals(0f,drag(crop.left.toFloat(),0f).split,0f)
        assertEquals(1f,drag((crop.left+crop.width).toFloat(),0f).split,0f)
        assertNull(size.copy(h=0).previewDrag(mode,state,crop.line,0f,24f))
        val letterbox=wide.previewSize(310,590,0,mode)
        assertNull(letterbox.previewDrag(mode,state,letterbox.crop(state).line,12f,24f))
        // A grip tucked in at either endpoint can still be pulled back.
        for(end in listOf(0f,1f)){
            val edge=state.copy(split=end)
            val x=size.crop(edge).line+(if(end==0f)15 else -15)
            val sweep=size.previewDrag(mode,edge,x,160f,24f)!!
            assertEquals(.5f,sweep(x+(.5f-end)*crop.width,160f).split,.0001f)
        }
    }

    @Test fun dragEitherStackedPaneTogetherAndLeaveOtherDragsForTheWindow(){
        val mode=Comparison.DUAL
        val start=VideoWindow(split=.73f)
        val size=wide.previewSize(340,237,0,mode)
        val top=size.previewDrag(mode,start,130f,40f,24f)!!
        val bottom=size.previewDrag(mode,start,130f,158f,24f)!!
        val next=top(130f,82f)
        assertEquals(next,bottom(130f,200f))
        assertTrue(next.canReset)
        assertEquals(start,next.reset())
        assertEquals(size.crop(next).v,size.crop(next,true).v,0f)
        assertNull(portrait.previewSize(340,620,0,mode).previewDrag(mode,start,120f,420f,24f))
        assertNull(size.previewDrag(Comparison.OFF,start,120f,40f,24f))
    }

    @Test fun minimumAndFullscreenWidthsPreserveAllActionsAndDragHandle(){
        for(density in listOf(1f,1.125f,1.5f,2.625f,3.5f)){
            fun dp(n:Int)=(n*density).roundToInt()
            for(large in listOf(true,false))for(width in 184..480){
                val spec=PreviewToolbar(dp(width),large,::dp)
                val count=4+(if(spec.expand)1 else 0)+(if(spec.settings)1 else 0)
                val left=dp(width)-spec.beauty-spec.key*count-(if(spec.fit)dp(44) else 0)
                assertTrue(left>=dp(26))
                assertTrue(spec.key>=dp(23))
                if(!spec.narrow)assertTrue(left>=dp(46))
                if(large)assertTrue(spec.expand)
                if(!large)assertFalse(spec.settings || spec.fit)
            }
        }
    }
}
