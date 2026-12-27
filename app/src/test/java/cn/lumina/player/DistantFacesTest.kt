package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class DistantFacesTest {
    private val left=FaceHint(82f,67f,14f,18f,.91f)
    private val right=left.copy(x=401f)

    private fun mesh(h:FaceHint)=FloatArray(956){if(it%2==0)h.x/480 else h.y/270}.apply{
        this[468]-=h.width/960;this[908]+=h.width/960
        this[21]-=h.height/540;this[305]+=h.height/540
        this[66]-=.32f*h.width/480;this[526]+=.32f*h.width/480
        this[27]+=.25f*h.height/270
    }

    @Test fun strongBoxStillRequiresIndependentFaceGeometry(){
        val distant=DistantFaces()
        val valid=mesh(left)
        var tries=0
        val faces=distant.find(480,270,0,{listOf(left)}){tile->
            tries++
            assertTrue(tile.left in 0..480-tile.side && tile.top in 0..270-tile.side)
            listOf(mesh(right),valid.copyOf().apply{this[27]=this[67]},
                valid.copyOf().apply{this[526]=this[66]})
        }
        assertTrue(faces.isEmpty())
        assertFalse(distant.active(0))
        assertEquals(2,tries)
        distant.find(480,270,60,{fail("too many searches");emptyList()}){emptyList()}
    }

    @Test fun rejectDuplicatesAndReconfirmBothCropsBetweenProposals(){
        val distant=DistantFaces()
        var proposals=0
        var scans=0
        fun frame(t:Long)=distant.find(480,270,t,{
            proposals++
            listOf(right.copy(score=.4f),left.copy(width=7f),left,left.copy(x=84f),right)
        }){tile->
            scans++
            listOf(mesh(if(tile.left<240)left else right))
        }
        assertEquals(2,frame(0).size)
        assertEquals(2,frame(60).size)
        assertEquals(1,proposals)
        assertEquals(4,scans)
        assertTrue(distant.find(480,270,90,{emptyList()}){emptyList()}.isEmpty())
        distant.clear()
        assertFalse(distant.active(90))
        assertEquals(2,frame(100).size)
        assertEquals(2,proposals)
    }

    @Test fun weakBoxesCannotStartOrRepeatedlyRecoverATrack(){
        val distant=DistantFaces()
        fun frame(t:Long,h:FaceHint)=distant.find(480,270,t,{listOf(h)}){listOf(mesh(h))}
        val weak=left.copy(score=.55f)
        assertTrue(frame(0,weak).isEmpty())
        assertEquals(1,frame(200,left).size)
        assertEquals(1,frame(400,weak).size)
        assertTrue(frame(600,weak).isEmpty())
        assertEquals(1,frame(800,left).size)
        assertTrue(frame(1000,right.copy(score=.55f)).isEmpty())
    }

    @Test fun seekingClearsProposalLockEvenBetweenFullFrameScans(){
        val search=FaceSearch()
        var proposals=0
        fun frame(t:Long,id:Int=2)=search.locate(480,270,id,t,{proposals++;listOf(right)}){tile->
            if(tile==null)emptyList() else listOf(mesh(right).apply{
                for(i in indices step 2){
                    this[i]=(this[i]*480-tile.left)/tile.side
                    this[i+1]=(this[i+1]*270-tile.top)/tile.side
                }
            })
        }
        for(t in listOf(100L,170L,120L))assertEquals(1,frame(t).size)
        assertEquals(2,proposals)
        assertEquals(1,frame(160,3).size)
        assertEquals(3,proposals)
    }

    @Test fun tinyFaceUsesFineGuideAndKeepsItsComplexionWeight(){
        val pixels=direct(480*270*4)
        for(i in 0 until 480*270)pixels.put(i*4+1,(70+i%165).toByte())
        val a=Guide.video(pixels,480,270)
        val b=Guide.video(pixels,480,270)
        assertEquals(160,a.w)
        assertArrayEquals(Guide.from(pixels,480,270).pixels,a.pixels)
        val p=mesh(left.copy(width=11f))
        assertNotNull(Registration.fit(p,a,b,true))
        val sample=Sample(1,0,listOf(p),guide=a)
        val face=FaceMesh()
        assertTrue(face.update(sample,0,1280,720,Look(),a))
        assertTrue(face.pose[6]>0f && face.pose[6]<.3f*Look().slim)
        assertEquals(1f,face.pose[13],0f)
    }

    @Test fun sparseSingleSubjectDoesNotLeaveAnotherMaskBehind(){
        val pixels=direct(480*270*4)
        for(i in 0 until 480*270)pixels.put(i*4+1,(70+i%165).toByte())
        val g=Guide.video(pixels,480,270)
        val track=Tracking(true)
        fun resolve(t:Long,h:FaceHint)=track.resolve(Sample(1,t,listOf(mesh(h)),guide=g),t,1280,720,g)
        assertEquals(1,resolve(0,left).size)
        val next=left.copy(y=left.y+15,width=12f)
        val q=resolve(200,next).single().p
        assertEquals(next.y/270,q[9],1e-6f)
        assertTrue(abs((q[908]-q[468])*480-left.width)<1.5f)
    }

    @Test fun repeatedSourceFrameDoesNotLeaveDuplicateAfterSuddenJump(){
        val pixels=direct(480*270*4)
        for(i in 0 until 480*270)pixels.put(i*4+1,(70+i%165).toByte())
        val guide=Guide.video(pixels,480,270)
        val t=Tracking(true)
        val first=Sample(42,0,listOf(mesh(left)),guide=guide)
        assertEquals(1,t.resolve(first,0,1280,720,guide).size)
        val next=Sample(42,80,listOf(mesh(left.copy(y=left.y+12))),guide=guide)
        assertEquals(1,t.resolve(next,80,1280,720,guide).size)
    }

    @Test fun onlySkinRingsExtendAboveForeheadAndRotateWithHead(){
        val face=FaceMesh()
        for(turn in 0..1){
            val p=mesh(left.copy(x=240f,y=135f,width=95f,height=130f))
            if(turn==1)for(i in p.indices step 2){
                val x=p[i]
                p[i]=1-p[i+1];p[i+1]=x
            }
            val copy=p.copyOf()
            assertTrue(face.update(Sample(turn,0,listOf(p)),0,480,480,Look()))
            // The first contour vertex is landmark 10. Check the inner
            // opaque edge, not just the outer transparent feather.
            if(turn==0)assertTrue(face.fill[6]<p[21]) else assertTrue(face.fill[5]>p[20])
            assertArrayEquals(copy,p,0f)
            assertEquals(130f*480/270,face.faceHeight,.01f)
        }
    }
}
