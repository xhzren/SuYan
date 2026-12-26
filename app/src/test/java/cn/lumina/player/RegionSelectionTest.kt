package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class RegionSelectionTest {
    private val bounds=Box(30,60,600,400)
    private val original=Box(100,120,200,160)
    private val draft=RegionSelection(bounds,48,20)

    private fun edit(x:Int,y:Int,toX:Int,toY:Int){
        draft.begin(x,y)
        draft.drag(toX,toY)
        assertFalse(draft.ready)
        draft.finish()
    }
    private fun draw(){
        edit(300,280,100,120)
        assertTrue(draft.ready)
        assertEquals(original,draft.box)
    }

    @Test fun clippedDrawMatchesTheProjectedPixels(){
        edit(0,10,680,700)
        assertEquals(bounds,draft.box)
        val source=CaptureInput(1200,800)
        assertEquals(source.region,source.selection(bounds,draft.box!!))
    }

    @Test fun edgesAndCornersRetainTheirOppositeAnchors(){
        for(i in -1..1)for(j in -1..1){
            if(i==0 && j==0)continue
            val region=RegionSelection(bounds,48,20)
            region.begin(100,120);region.drag(300,280);region.finish()
            region.begin(200+i*100,200+j*80)
            region.drag(200+i*130,200+j*100)
            region.finish()
            assertEquals(Box(if(i<0)70 else 100,if(j<0)100 else 120,
                if(i==0)200 else 230,if(j==0)160 else 180),region.box)
        }
    }

    @Test fun minimumSizeCannotFlipAndStillHasAMovableCenter(){
        draw()
        edit(100,120,500,500)
        assertEquals(Box(252,232,48,48),draft.box)
        edit(276,256,0,0)
        assertEquals(Box(30,60,48,48),draft.box)
    }

    @Test fun movementPreservesSizeAndCannotEscapeTheVideo(){
        draw()
        edit(200,200,800,900)
        assertEquals(Box(430,300,200,160),draft.box)
        edit(520,380,-10,-40)
        assertEquals(original.copy(x=30,y=60),draft.box)
    }

    @Test fun accidentalTouchAndSystemCancellationKeepThePreviousBox(){
        draw()
        edit(500,340,501,340)
        edit(210,205,210,205)
        assertEquals(original,draft.box)
        draft.begin(300,280);draft.drag(430,320)
        assertNotEquals(original,draft.box)
        draft.finish(cancelled=true)
        assertEquals(original,draft.box)
        assertTrue(draft.ready)
    }

    @Test fun tooSmallOrOutsideOnlyDoesNotEnableConfirmation(){
        edit(200,200,247,300)
        assertFalse(draft.ready)
        edit(30,0,200,60)
        assertNull(draft.box)
        draft.begin(50,100);draft.drag(220,400);draft.finish(cancelled=true)
        assertNull(draft.box)
    }

    @Test fun drawingOutsideReplacesTheRectangleOnlyAfterAMeaningfulDrag(){
        draw()
        edit(460,320,440,340)
        assertEquals(original,draft.box)
        edit(460,320,600,440)
        assertEquals(Box(460,320,140,120),draft.box)
    }

    @Test fun pinchTracksItsFocusWithoutJumpingOnLastFingerUp(){
        draw()
        draft.begin(150,200)
        draft.pinch(200,200,100f)
        draft.pinch(260,240,200f)
        draft.drag(600,440)
        draft.finish()
        assertEquals(Box(60,80,400,320),draft.box)
        assertTrue(draft.ready)
    }

    @Test fun pinchClampsBothLimitsAndCanBeCancelled(){
        draw()
        draft.begin(150,200)
        draft.pinch(200,200,100f)
        draft.pinch(200,200,1f)
        assertEquals(Box(170,176,60,48),draft.box)
        draft.pinch(200,200,1000f)
        assertEquals(Box(30,60,500,400),draft.box)
        draft.finish(cancelled=true)
        assertEquals(original,draft.box)
    }
}
