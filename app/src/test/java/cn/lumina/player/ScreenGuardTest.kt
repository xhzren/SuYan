package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class ScreenGuardTest {
    private val w=95
    private val h=119
    private fun image(value:Int=100,flags:(Int,Int)->Int={_,_->0}):ByteBuffer {
        val p=direct(w*h*4)
        for(y in 0 until h)for(x in 0 until w){
            repeat(3){p.put(value.toByte())}
            p.put((flags(x,y)*4).toByte())
        }
        return p.apply{rewind()}
    }
    private fun caption(x:Int=16)=image{u,v->if(u in x..x+25 && v in 49..53)7 else 0}
    private fun Guide.room(x:Int,y:Int)=clearance!![y*this.w+x].toInt() and 255

    @Test fun smallFrameAlphaIsRestoredAndLandmarksUseOriginalColors(){
        val p=caption()
        val g=ScreenGuard(w,h).analyze(p,0)
        assertEquals(0,p.position())
        for(i in 0 until w*h){
            assertEquals(255,p[4*i+3].toInt() and 255)
            for(k in 0..2)assertEquals(100,p[4*i+k].toInt())
        }
        assertTrue(g.pixels.all{it.toInt()==100})
        assertTrue(g.covered(8,16))
        assertFalse(g.covered(8,29))
    }
    @Test fun markersFollowCurrentFrameAndLeaveOlderGuideIntact(){
        val guard=ScreenGuard(w,h)
        val first=guard.analyze(caption(),0)
        val copy=first.clearance!!.clone()
        assertFalse(first.covered(23,16))
        val second=guard.analyze(caption(60),33)
        assertTrue(second.covered(23,16))
        assertEquals(0,first.room(8,16))
        var room=second.room(8,16)
        assertTrue(room in 1..9)
        for(i in 2..14){
            val next=guard.analyze(caption(60),i*33L)
            assertTrue(next.room(8,16)>=room)
            assertEquals(0,next.room(23,16))
            room=next.room(8,16)
        }
        assertTrue(room>64)
        assertArrayEquals(copy,first.clearance)
    }
    @Test fun oldMasksCannotCrossRestartsCutsOrLongPauses(){
        val guard=ScreenGuard(w,h)
        guard.analyze(caption(),0)
        guard.reset()
        assertEquals(255,guard.analyze(image(),33).room(8,16))
        guard.analyze(caption(),66)
        assertEquals(255,guard.analyze(image(15),99).room(8,16))
        guard.analyze(caption(),132)
        assertEquals(255,guard.analyze(image(),900).room(8,16))
    }
    @Test fun isolatedHighlightsAreNotControls(){
        val g=ScreenGuard(w,h).analyze(image{x,y->if(x%14==0 && y%14==0)7 else 0},0)
        assertTrue(g.clearance!!.all{it.toInt()==-1})
    }
    @Test fun shortLidEdgesAreNotProgressBars(){
        val g=ScreenGuard(w,h).analyze(image{x,y->
            if(y==50 && (x in 12..39 || x in 58..82))16 else 0
        },0)
        assertTrue(g.clearance!!.all{it.toInt()==-1})
    }
    @Test fun linesAndClosedButtonsKeepAFeatheredMargin(){
        val g=ScreenGuard(w,h).analyze(image{x,y->
            when{
                x in 12..80 && y==34->16
                x==15 && y in 65..109->32
                x in 40..60 && y in 73..91 && (x !in 42..58 || y !in 75..89)->5
                else->0
            }
        },0)
        assertEquals(0,g.room(16,11))
        assertEquals(0,g.room(5,27))
        assertEquals(0,g.room(16,27))
        assertTrue(g.room(16,13) in 8..18)
        assertTrue(g.room(16,15)>g.room(16,13))
    }
    @Test fun clearancesAreOptionalForOrdinaryPlayback(){
        val g=Guide.from(image(),w,h)
        assertNull(g.clearance)
        assertFalse(g.covered(6,16))
    }
}
