package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class PreviewTouchTest {
    private val full=Box(0,0,1080,2400)
    private val safe=Box(0,80,1080,2200)
    private val view=VideoWindow()
    private val crop=view.fit(full.w,full.h,1080,2400,true)
    private val selected=Box(180,460,540,1200)
    private val zoom=PreviewTouchMap(selected,crop,safe)

    @Test fun onlyAppPreviewsWithUniqueOriginCanInteract(){
        val input=CaptureInput(full.w,full.h)
        for(mode in Sharing.entries){
            val allowed=mode==Sharing.APP || mode==Sharing.APP_REGION
            assertEquals(if(allowed)full else null,mode.touchTarget(full,safe,input))
        }
        assertNull(Sharing.APP.touchTarget(full,safe,CaptureInput(540,1200)))
        assertNull(Sharing.APP.touchTarget(full,Box(0,80,1080,2240),CaptureInput(1080,2320)))
    }

    @Test fun selectedPixelsAreOffsetFromTheSharedTask(){
        val input=CaptureInput(safe.w,safe.h,selected)
        val target=Sharing.APP_REGION.touchTarget(full,safe,input)!!
        assertEquals(selected.copy(y=540),target)
        val map=PreviewTouchMap(target,crop,safe)
        assertFalse(map.direct)
        assertEquals(TouchPoint(450f,1140f),map.point(540f,1200f))
    }

    @Test fun exactFitAndSubpixelTextureRoundingKeepNativeTouch(){
        assertTrue(PreviewTouchMap(full,crop,safe).direct)
        assertTrue(PreviewTouchMap(full,view.fit(1080,2400,864,1920,true),safe).direct)
        assertFalse(PreviewTouchMap(full,crop.copy(u=.01f,du=.98f),safe).direct)
        assertFalse(PreviewTouchMap(full.copy(y=1),crop,safe).direct)
    }

    @Test fun fitRejectsBlackBarsAndOutOfBounds(){
        val src=Box(100,300,800,400)
        val map=PreviewTouchMap(src,view.fit(1080,2400,800,400),safe)
        assertNull(map.point(500f,929.99f))
        assertEquals(TouchPoint(100f,300f),map.point(0f,930f))
        assertEquals(TouchPoint(500f,500f),map.point(540f,1200f))
        assertNull(map.point(1080f,1200f))
        assertNull(map.point(500f,1470f))
        assertNull(map.point(Float.NaN,1200f))
    }

    @Test fun fillUsesTheVisibleUvsForBothOrientations(){
        val horizontal=PreviewTouchMap(Box(100,300,800,400),view.fit(1080,2400,800,400,true),safe)
        assertEquals(410f,horizontal.point(0f,1200f)!!.x,.001f)
        assertEquals(500f,horizontal.point(540f,1200f)!!.x,.001f)
        val vertical=PreviewTouchMap(Box(100,100,400,800),view.fit(2400,1080,400,800,true),safe)
        assertEquals(410f,vertical.point(1200f,0f)!!.y,.001f)
        assertEquals(500f,vertical.point(1200f,540f)!!.y,.001f)
    }

    @Test fun systemAreasCannotReceiveRemappedGestures(){
        val map=PreviewTouchMap(full,crop,safe)
        assertNull(map.point(540f,12f))
        assertNull(map.point(540f,2330f))
        assertNotNull(map.point(540f,1200f))
    }

    @Test fun dragUsesEntirePathAndConsumesUpOnce(){
        val s=PreviewStroke(zoom)
        s.down(20f,80f,120)
        s.move(200f,400f)
        s.move(200f,400f)
        assertEquals(TouchStroke(listOf(TouchPoint(190f,500f),TouchPoint(280f,660f),
            TouchPoint(680f,660f)),320),s.up(1000f,400f,440))
        assertNull(s.up(1000f,400f,445))
    }

    @Test fun cancelledMultitouchAndOutOfFrameCannotBecomeTaps(){
        val s=PreviewStroke(zoom)
        s.down(1f,2f,50)
        s.cancel()
        assertNull(s.up(1f,2f,100))
        s.down(-1f,2f,50)
        assertNull(s.up(1f,2f,100))
        s.down(1f,2f,50)
        s.move(350f,2400f)
        assertNull(s.up(1f,2f,100))
        s.down(1f,2f,50)
        assertNull(s.up(1f,-1f,100))
    }

    @Test fun tapLongPressAndStaleGestures(){
        val s=PreviewStroke(zoom)
        fun hold(duration:Long):TouchStroke?{
            s.down(540f,1200f,500)
            return s.up(540f,1200f,500+duration)
        }
        assertEquals(TouchStroke(listOf(TouchPoint(450f,1060f)),32),hold(2))
        assertEquals(650L,hold(650)!!.duration)
        assertEquals(1500L,hold(2200)!!.duration)
        assertNull(hold(6000))
        assertNull(hold(-1))
    }
}
