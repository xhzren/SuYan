package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class SceneBoundaryTest {
    private fun image(w:Int=288,h:Int=216,pixel:(Int,Int)->Int):Guide{
        val bytes=direct(w*h*4)
        for(y in 0 until h)for(x in 0 until w)
            bytes.put((y*w+x)*4+1,pixel(x,y).toByte())
        return Guide.from(bytes,w,h)
    }
    private fun pattern(x:Int,y:Int)=if((x/12+y/12)%2==0)50 else 190

    @Test fun rejectsFlashAndPartialOcclusion(){
        val a=image{ x,y->pattern(x,y) }
        assertFalse(SceneBoundary.changed(null,a))
        assertFalse(SceneBoundary.changed(a,a))
        assertFalse(SceneBoundary.changed(a,image{x,y->pattern(x,y)+50}))
        assertFalse(SceneBoundary.changed(a,image{x,y->if(x<90)18 else pattern(x,y)}))
        assertFalse(SceneBoundary.changed(a,image(192,216){_,_->0}))
        assertTrue(SceneBoundary.changed(a,image{x,y->240-pattern(x,y)}))
        assertTrue(SceneBoundary.changed(a,image{_,_->0}))
    }

    @Test fun barsDoNotHideCutOrInventOne(){
        fun boxed(reverse:Boolean)=image{x,y->
            if(y<54 || y>=162)0 else if(reverse)240-pattern(x,y) else pattern(x,y)
        }
        assertTrue(SceneBoundary.changed(boxed(false),boxed(true)))
        assertFalse(SceneBoundary.changed(boxed(false),boxed(false)))
        assertFalse(SceneBoundary.changed(image{_,_->0},image{_,_->4}))
    }

    @Test fun reserveCannotOverwriteActiveDetectorOrQueueRegularFrames(){
        val pool=DetectorBuffers()
        val regular=pool.acquire(16,false)!!
        regular.putInt(7)
        assertNull(pool.acquire(16,false))
        val cut=pool.acquire(16,true)!!
        cut.putInt(9)
        assertNull(pool.acquire(16,true))
        assertEquals(7,regular.getInt(0))
        pool.release(regular)
        assertNull(pool.acquire(16,false))
        val next=pool.acquire(32,true)!!
        assertEquals(32,next.capacity())
        assertEquals(9,cut.getInt(0))
        pool.release(cut);pool.release(next)
        assertSame(next,pool.acquire(32,false))
        assertEquals(0,next.position())
    }

    @Test fun delayedDisplayAndDecoderCrossCutsIndependently(){
        val q=ShotTimeline()
        q.reset()
        val a=Sample(q.latest,0,emptyList())
        q.append();q.cut()
        val b=Sample(q.latest,33,emptyList())
        val pair=Results(b,a)
        assertSame(a,pair.forFrame(q.forFrame(true),0))
        assertNull(Results(a,null).forFrame(q.forFrame(false),33))
        assertSame(b,pair.forFrame(q.forFrame(false),33))
        q.append();q.cut()
        assertSame(b,pair.forFrame(q.forFrame(true),33))
        assertNull(pair.forFrame(q.forFrame(false),66))
        q.reset()
        assertNull(pair.forFrame(q.forFrame(true),66))
    }

    @Test fun timingCountsDisplayedCutsAndNotRepaints(){
        val stats=ShotStats()
        stats.record(2,33,true);stats.record(2,66,false)
        assertEquals(0,stats.cuts)
        assertEquals(0L,stats.firstFace)
        stats.record(4,99,false)
        assertNull(stats.firstFace)
        stats.record(4,99,false);stats.record(4,132,true);stats.record(4,200,true)
        assertEquals(1,stats.cuts)
        assertEquals(33L,stats.firstFace)
        assertTrue("33 ms" in stats.line())
        stats.reset()
        assertNull(stats.firstFace)
        assertEquals(0,stats.cuts)
    }

    @Test fun squareShotTriesUprightAndSidewaysBeforeNextFrame(){
        val search=FaceSearch()
        val calls=mutableListOf<Tile?>()
        for(id in 1..2){
            calls.clear()
            search.locate(384,384,id,id*33L){calls.add(it);emptyList()}
            assertNull(calls.first())
            assertTrue(calls.any{it?.turn==1})
        }
    }

    @Test fun coverageCountsOnlyUniquePresentationsAfterFirstLock(){
        val q=ShotStats()
        q.record(3,10,false)
        assertNull(q.emptyPercent)
        q.record(3,10,true)
        q.record(3,40,false)
        repeat(3){q.record(3,40,true)}
        assertEquals(50f,q.emptyPercent!!,0f)
        assertNull(q.recoveryMs)
        assertTrue("等待中" in q.coverage())
        q.record(3,73,false);q.record(3,106,true)
        assertEquals(66L,q.recoveryMs)
        assertEquals(50f,q.emptyPercent!!,0f)
        q.record(4,150,false)
        assertNull(q.recoveryMs)
        assertNull(q.emptyPercent)
        assertEquals(1,q.cuts)
    }
}
