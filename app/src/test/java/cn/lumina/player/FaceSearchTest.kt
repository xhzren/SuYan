package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class FaceSearchTest {
    private fun sample(x:Float=.5f,y:Float=.5f,width:Float=.18f):FloatArray {
        val p=FloatArray(956){if(it%2==0)x else y}
        p[468]-=width*.5f;p[908]+=width*.5f
        p[66]-=width*.3f;p[526]+=width*.3f
        p[21]-=width*.7f;p[305]+=width*.6f
        return p
    }
    @Test fun rawCropIsPackedAndReprojected(){
        val pixels=direct(8*6*4)
        for(i in 0 until 8*6)pixels.putInt(i*4,i)
        val tile=Tile(3,1,3)
        val cut=tile.extract(pixels,8,direct(500))
        assertTrue(cut.isDirect)
        assertEquals(36,cut.capacity())
        assertEquals(0,pixels.position())
        assertArrayEquals(intArrayOf(11,12,13,19,20,21,27,28,29),IntArray(9){cut.int})
        val coords=floatArrayOf(0f,0f,1f,1f)
        assertArrayEquals(floatArrayOf(.375f,1f/6,.75f,4f/6),tile.project(coords,8,6),1e-6f)
        assertEquals(0f,coords[0],0f)
    }
    @Test fun stableTileAndFullRescan(){
        val q=FaceSearch()
        val calls=mutableListOf<Tile?>()
        fun frame(time:Long,epoch:Int=1)=q.locate(480,288,epoch,time){tile->
            calls.add(tile)
            if(tile==null)emptyList() else listOf(sample())
        }
        val first=frame(0).single()
        assertEquals(.5f,first[8],.0001f)
        assertEquals(.5f,first[9],.0001f)
        assertEquals(listOf(null,Tile(144,48,192)),calls)
        calls.clear()
        frame(100);frame(200);frame(300);frame(400)
        assertTrue(calls.size==4 && calls.all{it==Tile(144,48,192)})
        calls.clear();frame(500)
        assertNull(calls.first())
        calls.clear();frame(0,2)
        assertNull(calls.first())
    }
    @Test fun retryRejectsWrongFaceAndExpires(){
        val q=FaceSearch()
        q.locate(480,288,1,0){if(it==null)emptyList() else listOf(sample())}
        val calls=mutableListOf<Tile?>()
        fun miss(t:Long,dx:Float)=q.locate(480,288,1,t){tile->
            calls.add(tile)
            if(tile!=null && tile.side<192)listOf(sample(.5f+dx,.5f,.365f)) else emptyList()
        }
        assertTrue(miss(33,.36f).isEmpty())
        assertEquals(2,calls.size)
        val recovered=miss(66,0f).single()
        // A 95-pixel crop starts at x=193. Its geometric centre is x=240.5.
        assertEquals(Tile(193,97,95),calls.last())
        assertEquals(240.5f/480f,recovered[8],1e-6f)
        calls.clear()
        assertTrue(miss(400,0f).isEmpty())
        assertNull(calls.first())
        assertTrue(calls.none{it!=null && it.side<192})
    }
    @Test fun normalPortraitAndTwoFacesKeepWideDetection(){
        val q=FaceSearch()
        for(faces in listOf(listOf(sample(width=.38f)),listOf(sample(.2f),sample(.75f)))){
            val found=q.locate(288,480,0,0){assertNull(it);faces}
            assertEquals(faces,found)
        }
    }
    @Test fun missingSubjectDoesNotLeaveAHeldMask(){
        val q=FaceSearch()
        val tiles=mutableListOf<Tile>()
        for(i in 0..30){
            val result=q.locate(288,480,1,i*33L){tile->
                if(tile!=null)tiles.add(tile)
                emptyList()
            }
            assertTrue(result.isEmpty())
        }
        assertTrue(tiles.size in 10..16)
        assertTrue(tiles.any{it.top==0} && tiles.any{it.top==288})
        assertTrue(tiles.filterNot{it.mirror}.all{it.left in 0..96})
        val padded=tiles.filter{it.mirror}
        assertTrue(padded.isNotEmpty())
        assertTrue(padded.all{it.left>=-it.side/3 && it.left+it.side<=288+it.side/3})
    }
    @Test fun gradualReturnAfterLongLossButNotOnSeek(){
        val mesh=FaceMesh()
        fun draw(ms:Long,seen:Boolean,epoch:Int=0):Float{
            val r=Sample(epoch,ms,if(seen)listOf(sample()) else emptyList())
            return if(mesh.update(r,ms,480,288,Look()))mesh.pose[13] else 0f
        }
        assertEquals(1f,draw(0,true),0f)
        draw(100,false);draw(200,false);assertEquals(0f,draw(300,false),0f)
        var previous=0f
        for(i in 0..4){
            val value=draw(333L+33*i,true)
            assertTrue(value>=previous && value-previous<=.32f)
            previous=value
        }
        assertEquals(1f,previous,0f)
        assertEquals(1f,draw(0,true,1),0f)
    }
}
