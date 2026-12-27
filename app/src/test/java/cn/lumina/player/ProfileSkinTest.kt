package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class ProfileSkinTest {
    private val rect=floatArrayOf(0f,0f,1f,1f)
    private val right=FaceHint(100f,80f,42f,64f,.88f,
        floatArrayOf(108f,69f,110f,68f,117f,81f,108f,93f,111f,94f))
    private val left=right.copy(keypoints=FloatArray(10){i->
        if(i%2==0)200f-right.keypoints!![i] else right.keypoints!![i]})
    private fun region(vararg hints:FaceHint)=ProfileSkin.from(hints.toList(),200,160,rect)
    private fun frame(shift:Int=0,blank:Boolean=false):Guide{
        val pixels=direct(200*160*4)
        for(y in 0 until 160)for(x in 0 until 200){
            val k=if(blank)113 else (x-shift)*23+y*7
            pixels.put(4*(y*200+x)+1,k.toByte())
        }
        return Guide.video(pixels,200,160)
    }

    @Test fun fivePointsMustDescribeOnePlausibleProfile(){
        assertEquals(1,region(right,right.copy(x=101f))!!.side)
        assertEquals(-1,region(left)!!.side)
        assertNull(region(right.copy(keypoints=null)))
        assertNull(region(right.copy(score=.51f)))
        assertNull(region(right.copy(keypoints=FloatArray(10))))
        assertNull(region(right.copy(keypoints=right.keypoints!!.copyOf().apply{this[4]=Float.NaN})))
        assertNull(region(right.copy(keypoints=right.keypoints!!.copyOf().apply{this[4]=102f})))
        assertNull(region(right,right.copy(x=160f)))
        assertNull(ProfileSkin.from(listOf(right),200,160,floatArrayOf(.45f,0f,1f,1f)))
    }

    @Test fun requireNewEvidenceAfterCutSeekGapOrChangeOfSide(){
        val q=ProfileSearch()
        val a=frame()
        fun observe(time:Long,id:Int=1,hint:FaceHint=right)=q.confirm(id,time,a,region(hint))
        assertNull(observe(0))
        assertNotNull(observe(67))
        assertNull(observe(133,2))
        assertNull(observe(66,2))
        assertNull(observe(350,2))
        assertNull(observe(417,2,left))
        assertNotNull(observe(484,2,left))
        assertNull(q.confirm(2,550,a,null))
        assertNull(observe(616,2,left))
    }

    @Test fun shareProposalButNeverReportASyntheticMesh(){
        val q=FaceSearch()
        val image=frame()
        var calls=0
        fun find(t:Long,allow:Boolean=true)=q.analyze(200,160,1,t,image,rect,allow,
            {calls++;listOf(right)}){emptyList()}
        assertNull(find(0).profile)
        assertEquals(1,calls)
        val result=find(66)
        assertEquals(2,calls)
        assertTrue(result.faces.isEmpty())
        assertEquals(0,result.candidateCount)
        assertNotNull(result.profile)
        assertNull(find(133,false).profile)
        assertNull(find(200).profile)
    }

    @Test fun skinOnlyCannotWarpOrSurviveIdentityRejectionAndLostTexture(){
        val g=frame()
        val q=region(right)!!.copy(strength=.87f)
        val s=Sample(2,100,emptyList(),guide=g,profile=q)
        val mesh=FaceMesh(true)
        val look=Look.looks.getValue("冻龄")
        assertTrue(mesh.update(s,133,800,640,look,frame(2)))
        assertTrue(mesh.skinOnly)
        assertNull(mesh.visibleTracks[0])
        assertTrue(mesh.fill.hasRemaining() && mesh.cut.hasRemaining())
        assertFalse(mesh.lips.hasRemaining())
        assertEquals(408f,mesh.pose[0],.01f)
        assertEquals(.87f,mesh.pose[13],.001f)
        for(i in listOf(6,7,12,14))assertEquals(0f,mesh.pose[i],0f)
        assertTrue(mesh.pose[15]<0f)
        assertFalse(mesh.update(s,134,800,640,look,frame(blank=true)))
        assertFalse(mesh.update(s,250,800,640,look,g))
        assertFalse(mesh.update(s.copy(match=RoleMatch(null)),133,800,640,look,g))
        assertFalse(mesh.update(s.copy(match=RoleMatch(Any())),133,800,640,look,g))
        assertFalse(mesh.skinOnly)
    }

    @Test fun oneConflictingMeshCannotStealTheProfileButTwoRestoreNormalTracking(){
        val search=FaceSearch()
        val g=frame()
        val face=FloatArray(956){.5f}.apply{
            this[468]=.40f;this[908]=.60f
            this[66]=.43f;this[526]=.57f
            this[21]=.30f;this[305]=.70f
        }
        fun next(i:Int)=search.analyze(200,160,1,i*66L,g,rect,true,{listOf(right)}){tile->
            if(i>=4 && tile==null)listOf(face) else emptyList()
        }
        repeat(4){next(it)}
        val disputed=next(4)
        assertTrue(disputed.faces.isEmpty())
        assertNotNull(disputed.profile)
        val normal=next(5)
        assertNull(normal.profile)
        assertSame(face,normal.faces.single())
    }
}
