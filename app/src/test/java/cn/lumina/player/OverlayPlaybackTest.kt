package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class OverlayPlaybackTest {
    private val display=Box(0,0,1080,2400)
    private val dock=Box(0,1520,1080,800)

    @Test fun detachDuringSelectionCannotAlsoCancelOrReopenCompactBar(){
        val gesture=PickerGesture()
        var previews=0
        var bars=0
        fun cancel()=gesture.finish{bars++}
        gesture.down()
        gesture.finish{previews++;cancel()}
        cancel()
        assertEquals(1,previews)
        assertEquals(0,bars)
        gesture.down()
        cancel()
        cancel()
        gesture.finish{previews++}
        assertEquals(1,previews)
        assertEquals(1,bars)
    }

    @Test fun closingARegionKeepsTheProjection(){
        assertEquals(PreviewExit.PICK_AGAIN,Sharing.SCREEN_REGION.closePreview())
        assertEquals(PreviewExit.PICK_AGAIN,Sharing.APP_REGION.closePreview())
        assertEquals(PreviewExit.STOP,Sharing.APP.closePreview())
    }

    @Test fun onlyIndependentVideoCanCoverItsSource(){
        assertEquals(display,Sharing.APP.viewingArea(display,dock))
        assertEquals(display,Sharing.APP_REGION.viewingArea(display,dock))
        assertEquals(dock,Sharing.SCREEN_REGION.viewingArea(display,dock))
    }

    @Test fun appRegionExcludesLetterboxAndAccountsForWindowOffset(){
        val app=CaptureInput(1920,1080)
        val shown=app.fittedIn(Box(32,50,960,1440))
        assertEquals(Box(32,500,960,540),shown)
        assertEquals(Box(0,0,1920,1080),app.selection(shown,display))
        assertEquals(Box(160,120,800,400),app.selection(shown,Box(112,560,400,200)))
        assertNull(app.selection(shown,Box(70,200,600,200)))
        assertEquals(Box(0,0,200,200),app.selection(shown,Box(0,200,132,400)))
    }

    @Test fun portraitTaskFitsInLandscape(){
        val app=CaptureInput(720,1440)
        val shown=app.fittedIn(Box(0,0,2400,1080))
        assertEquals(Box(930,0,540,1080),shown)
        assertEquals(Box(0,0,360,720),app.selection(shown,Box(900,0,300,540)))
        assertNull(app.selection(shown,Box(1470,20,40,40)))
    }

    @Test fun fullBleedCoversEveryPixelWithNoStretch(){
        val targets=listOf(1080 to 2400,2400 to 1080,721 to 1601,480 to 406)
        val inputs=listOf(720 to 1280,1920 to 1080,640 to 640,1080 to 2400)
        for((w,h) in targets)for((sw,sh) in inputs){
            val crop=VideoWindow().fit(w,h,sw,sh,true)
            assertEquals(0,crop.left)
            assertEquals(0,crop.top)
            assertEquals(w,crop.width)
            assertEquals(h,crop.height)
            assertEquals(w.toFloat()/h,sw*crop.du/(sh*crop.dv),.0001f)
            assertEquals(.5f,crop.u+crop.du/2,.0001f)
            assertEquals(.5f,crop.v+crop.dv/2,.0001f)
        }
    }

    @Test fun returningToFitRestoresAllContent(){
        val frame=VideoWindow()
        assertTrue(frame.fit(1080,2400,1280,720,true).du<1f)
        val fit=frame.fit(1080,2400,1280,720)
        assertEquals(1f,fit.du,0f)
        assertEquals(1f,fit.dv,0f)
        assertEquals(608,fit.height)
    }
}
