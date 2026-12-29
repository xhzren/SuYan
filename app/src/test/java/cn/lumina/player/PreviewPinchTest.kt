package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class PreviewPinchTest {
    private val screen=Box(40,32,1800,950)
    private val start=Box(480,200,480,310)
    private val pair=FingerPair(720f,375f,200f)
    private val pinch=PreviewPinch(start,pair,screen,40,184,64)

    @Test fun toolBarStaysFixedWhileVideoDoublesAboutCenter(){
        assertEquals(Box(240,65,960,580),pinch.at(pair.copy(span=400f)))
        assertEquals(Box(600,268,240,175),pinch.at(pair.copy(span=100f)))
    }
    @Test fun offCenterFocusFollowsBothFingersWithoutDrift(){
        val from=FingerPair(600f,300f,100f)
        val scale=PreviewPinch(start,from,screen,40,184,64)
        assertEquals(Box(560,210,720,445),scale.at(FingerPair(740f,340f,150f)))
        repeat(1000){scale.at(from.copy(span=it.toFloat()))}
        assertEquals(start,scale.at(from))
    }
    @Test fun roundingAndClampingKeepControlsReachable(){
        val small=pinch.at(pair.copy(span=0f))
        assertEquals(184,small.w)
        assertTrue(small.h>=104)
        val largest=pinch.at(FingerPair(5000f,-200f,9999f))
        assertEquals(screen.right,largest.right)
        assertEquals(screen.y,largest.y)
        assertEquals(screen.h,largest.h)
        assertTrue(largest.inside(screen))
        assertEquals(start,PreviewPinch(start,pair.copy(span=0f),screen,40,184,64).at(pair))
    }
    @Test fun portraitAndLandscapeStayOutsideSharedRegion(){
        val sources=listOf(Box(40,50,880,870),Box(70,600,1620,370))
        for(source in sources){
            val dock=screen.dock(source,10,210,116)!!
            val frame=dock.place(240,410,dock.x,dock.y)
            val scale=PreviewPinch(frame,FingerPair(frame.x+80f,frame.y+160f,96f),dock,40,184,64)
            for(span in 0..1500 step 3){
                val box=scale.at(FingerPair(1500f-span,span.toFloat(),span.toFloat()))
                assertTrue(box.inside(dock))
                assertFalse(box.overlaps(source))
                assertTrue(box.w>=184)
                assertTrue(kotlin.math.abs((box.h-40)*240-(frame.h-40)*box.w)<400)
            }
        }
    }
    @Test fun captureIsUnchangedByResizingAnyPreview(){
        for(mode in Sharing.entries.filterNot{it.inPlace}){
            val input=CaptureInput(1920,1080,if(mode.framed)Box(40,40,720,540) else Box(0,0,1920,1080))
            val room=mode.viewingArea(screen,screen.dock(input.region,10,210,116)?:screen)
            val box=room.place(260,180,room.x,room.y)
            val next=PreviewPinch(box,pair,room,40,184,64).at(pair.copy(span=350f))
            assertTrue(next.w>box.w && next.h>box.h)
            assertTrue(next.inside(room))
            if(!mode.appOnly)assertFalse(input.region.overlaps(next))
        }
    }
}
