package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class PoseSearchTest {
    private fun raw(tile:Tile,w:Int,h:Int):IntArray {
        val data=direct(w*h*4)
        for(i in 0 until w*h)data.putInt(4*i,i+1)
        val result=tile.extract(data,w,direct(tile.side*tile.side*4+16))
        assertEquals(0,data.position())
        assertEquals(tile.side*tile.side*4,result.remaining())
        return IntArray(tile.side*tile.side){result.int}
    }
    @Test fun allQuarterTurnsReturnToOriginalPixels(){
        for(turn in listOf(-1,1,2)){
            val tile=Tile(1,1,4,turn)
            val patch=raw(tile,7,5)
            for(i in patch.indices){
                val p=tile.project(floatArrayOf((i%4+.5f)/4,(i/4+.5f)/4),7,5)
                assertEquals((p[1]*5).toInt()*7+(p[0]*7).toInt()+1,patch[i])
            }
        }
    }
    @Test fun paddingIsDetectorOnlyAndDoesNotFoldLandmarks(){
        val t=Tile(-2,0,4,mirror=true)
        assertArrayEquals(intArrayOf(2,1,1,2,6,5,5,6,10,9,9,10,14,13,13,14),raw(t,4,4))
        assertEquals(-.25f,t.project(floatArrayOf(.25f,.5f),4,4)[0],.00001f)
        assertArrayEquals(intArrayOf(1,1,1,2),raw(t.copy(mirror=false),4,4).copyOf(4))
        assertArrayEquals(intArrayOf(3,4,4,3),raw(t.copy(left=2),4,4).copyOf(4))
    }
    @Test fun expandedProfileUsesCentralHalfAndInvertsScale(){
        val t=Tile(0,0,4,profile=true)
        assertArrayEquals(intArrayOf(2,2,3,3,6,6,7,7,10,10,11,11,14,14,15,15),raw(t,4,4))
        assertArrayEquals(floatArrayOf(.25f,.3f,.75f,.8f),
            t.project(floatArrayOf(0f,.3f,1f,.8f),4,4),1e-6f)
    }

    private fun face(x:Float=.5f,y:Float=.5f,roll:Float=0f,width:Float=.34f):FloatArray {
        val p=FloatArray(956){if(it%2==0)x else y}
        fun point(i:Int,u:Float,v:Float){
            p[2*i]=x+width*(u*cos(roll)-v*sin(roll))
            p[2*i+1]=y+width*(u*sin(roll)+v*cos(roll))
        }
        point(234,-.5f,0f);point(454,.5f,0f)
        point(33,-.32f,-.20f);point(263,.32f,-.20f)
        point(10,0f,-.7f);point(152,0f,.6f)
        point(61,-.18f,.25f);point(291,.18f,.25f)
        point(133,-.12f,-.20f);point(145,-.195f,-.16f);point(159,-.195f,-.24f)
        return p
    }
    @Test fun sidewaysLockUsesOneProbeAndResetsOnSeek(){
        val q=FaceSearch()
        val p=face(roll=1.56f)
        val calls=mutableListOf<Tile?>()
        fun find(id:Int,pts:Long)=q.locate(400,400,id,pts){t->
            calls.add(t)
            if(t==null)listOf(p,p.copyOf()) else listOf(face())
        }
        val found=find(1,0).single()
        assertTrue(found[527]>found[67])
        assertNull(calls[0]);assertEquals(1,calls[1]!!.turn)
        calls.clear();find(1,33)
        assertEquals(1,calls.size);assertEquals(1,calls[0]!!.turn)
        calls.clear();find(2,0)
        assertNull(calls[0])
    }
    @Test fun distinctFacesAreNotReplacedByOneRotatedCrop(){
        val faces=listOf(face(.2f,roll=1.57f),face(.8f))
        assertEquals(faces,FaceSearch().locate(400,400,1,0){assertNull(it);faces})
    }
    @Test fun reflectedCopyWithNoRealVisibleFeaturesIsRejected(){
        val q=PoseSearch()
        assertTrue(q.probe(320,480,0,1){listOf(face(x=.02f,width=.13f))}.isEmpty())
        assertFalse(q.active(5))
        val partial=q.probe(320,480,20,1){listOf(face(x=.16f,width=.50f))}
        assertEquals(1,partial.size)
        assertTrue(q.active(50))
        assertFalse(q.active(295))
    }
    @Test fun eyeCentreRotatesWithTheHead(){
        val mesh=FaceMesh(true)
        fun eye(angle:Float):Pair<Float,Float>{
            val p=face(roll=angle)
            assertTrue(mesh.update(Sample(1,0,listOf(p)),0,480,480,Look()))
            return Pair(mesh.eyes[0]-240f,mesh.eyes[1]-240f)
        }
        val a=eye(0f);val b=eye(1.5707964f)
        assertEquals(-a.second,b.first,.001f)
        assertEquals(a.first,b.second,.001f)
    }
    @Test fun partialToWholeDoesNotPaintTwice(){
        val mesh=FaceMesh(true)
        val rgba=direct(400*400*4)
        for(i in 0 until 400*400)rgba.put(i*4+1,(60+i%113).toByte())
        val g=Guide.from(rgba,400,400)
        for((index,cx) in listOf(.0f,.5f,1f,.5f).withIndex()){
            val p=face(cx,width=.76f)
            val time=33L*index
            assertTrue(mesh.update(Sample(1,time,listOf(p),guide=g),time,400,400,Look(),g))
            assertEquals(1,mesh.nf)
            assertEquals(1f,mesh.pose[13],0f)
        }
    }

    @Test fun narrowProfileKeepsASkinWorkingAreaWithoutMovingLandmarks(){
        val p=face().apply{
            this[468]=.41f;this[908]=.59f
            this[66]=.44f;this[526]=.56f
            this[8]=.414f
        }
        val before=p.copyOf()
        val mesh=FaceMesh(true)
        assertTrue(mesh.update(Sample(1,0,listOf(p)),0,480,480,Look()))
        assertEquals(.63f*mesh.faceHeight,mesh.pose[4],.001f)
        assertArrayEquals(before,p,0f)
        val right=(0 until mesh.fill.limit() step 5).maxOf{mesh.fill.get(it)}
        assertTrue(right<.70f)
    }
    @Test fun isolatedTinyTextureNeedsASecondMatchingCrop(){
        val q=FaceSearch()
        val one=q.locate(480,288,0,0){
            if(it!=null && it.turn==0 && it.side==192)listOf(face(width=.083f)) else emptyList()
        }
        assertTrue(one.isEmpty())
        val two=FaceSearch().locate(480,288,1,0){
            if(it==null)emptyList() else listOf(face(width=16f/it.side))
        }
        assertEquals(1,two.size)
    }

    @Test fun reacquireCentralSmallFaceDuringPoseSweep(){
        val search=FaceSearch()
        var visible=false
        val centre=Tile(144,48,192)
        fun step(i:Int)=search.locate(480,288,0,67L*i){tile->
            if(visible && tile==centre)listOf(face(width=.22f)) else emptyList()
        }
        assertTrue(step(0).isEmpty())
        visible=true
        assertTrue((1..3).any{step(it).size==1})
    }
    @Test fun lossDuringRollUsesRecentOffCentreCropAndTimesOut(){
        val q=PoseSearch()
        val tracked=face(x=.25f,roll=-1.5f,width=.15f)
        q.remember(0,listOf(tracked))
        var window:Tile?=null
        q.retry(480,240,40){window=it;emptyList()}
        assertEquals(-1,window!!.turn)
        assertEquals(120,window!!.left+window!!.side/2)
        q.retry(480,240,80){error("retry should be rate limited")}
        q.retry(480,240,240){error("expired")}
        q.reset()
        q.retry(480,240,0){error("seek")}
    }
    @Test fun expiredLockCanOnlySuggestWhereToLookAndNeverReturnsStalePoints(){
        val q=PoseSearch()
        val p=face(roll=3.14f)
        q.remember(0,listOf(p))
        assertFalse(q.active(400))
        val probes=mutableListOf<Int>()
        assertTrue(q.probe(400,400,400,3){t->probes.add(t!!.turn);emptyList()}.isEmpty())
        assertEquals(listOf(2,-1),probes)
        val hit=q.probe(400,400,600,3){t->if(t!!.turn==2)listOf(face()) else emptyList()}
        assertEquals(1,hit.size)
        assertNotSame(p,hit.single())
        assertFalse(q.active(2200))
        q.probe(400,400,2200,3){t->assertNotEquals(2,t!!.turn);emptyList()}
    }
}
