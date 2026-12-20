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
    private fun ByteArray.room(x:Int,y:Int)=this[y*(w/3)+x].toInt() and 255

    @Test fun protectionCannotRewriteTheSampleOrItsPosition(){
        val p=caption()
        val copy=ByteArray(p.remaining())
        p.duplicate().get(copy)
        val field=ScreenGuard(w,h).analyze(p,0)
        assertEquals(0,p.position())
        assertEquals(ByteBuffer.wrap(copy),p)
        assertEquals(0,field.room(8,16))
        assertEquals(12*8,field.room(8,29))
    }
    @Test fun markersFollowCurrentFrameAndLeaveOlderGuideIntact(){
        val guard=ScreenGuard(w,h)
        val first=guard.analyze(caption(),0)
        val copy=first.clone()
        assertTrue(first.room(23,16)>10)
        val second=guard.analyze(caption(60),33)
        assertEquals(0,second.room(23,16))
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
        assertArrayEquals(copy,first)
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
        assertTrue(g.all{it.toInt()==-1})
    }
    @Test fun shortLidEdgesAreNotProgressBars(){
        val g=ScreenGuard(w,h).analyze(image{x,y->
            if(y==50 && (x in 12..39 || x in 58..82))16 else 0
        },0)
        assertTrue(g.all{it.toInt()==-1})
    }
    @Test fun darkContoursAndSmallHighlightsDoNotSuppressBeauty(){
        val g=ScreenGuard(w,h).analyze(image{x,y->
            when{
                x in 25..29 && y in 14..17->7
                x in 12..76 && y==40->1
                x in 61..62 && y in 58..87->32
                else->0
            }
        },0)
        assertTrue(g.all{it.toInt()==-1})
    }
    @Test fun anIsolatedArcIsNotAnOutlinedLabel(){
        val g=ScreenGuard(w,h).analyze(image{x,y->
            val column=x*(w/3)/w
            val row=y*(h/3)/h
            if(column in 7..12 && row==14+(column-7)/2)1 else 0
        },0)
        assertTrue(g.all{it.toInt()==-1})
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
    @Test fun optionalProtectionDoesNotChangeRegistration(){
        val p=caption()
        val before=Guide.from(p,w,h)
        ScreenGuard(w,h).analyze(p,0)
        val after=Guide.from(p,w,h)
        assertArrayEquals(before.pixels,after.pixels)
        assertTrue(before.sameStill(after))
    }

    @Test fun hairAgainstABrightWindowIsNotType(){
        val guard=ScreenGuard(w,h)
        for(shift in 0..9){
            val p=image{x,y->
                val edge=30+shift+(y-21)/5
                if(y in 21..79 && x in edge..edge+2)5 else 0
            }
            assertTrue(guard.analyze(p,shift*33L).all{it.toInt()==-1})
        }
    }

    @Test fun aStrandTouchingTypeDoesNotBecomePartOfTheLabel(){
        val p=image{x,y->
            when{
                x in 12..83 && y in 66..77->7
                x in 49..50 && y in 51..65->1
                else->0
            }
        }
        val g=ScreenGuard(w,h).analyze(p,0)
        assertEquals(0,g.room(16,23))
        assertTrue(g.room(16,17)>=24)
    }
}
