package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class DebugOptionsTest {
    @Test fun defaultOffAndIndependentSelection(){
        val initial=DebugOptions.decode(0)
        assertFalse(initial.active || initial.graphics || initial.text || initial.needsFaces)
        for(item in Diagnostic.entries){
            val one=initial.change(item,true)
            assertEquals(listOf(item),Diagnostic.entries.filter{it in one})
            assertEquals(item!=Diagnostic.TIMING,one.needsFaces)
            assertTrue(one.graphics xor one.text)
            val paused=one.master(false)
            assertTrue(paused.selected(item))
            assertFalse(item in paused)
            assertEquals(one,DebugOptions.decode(paused.encode()).master(true))
            assertEquals(initial,one.change(item,false))
        }
        assertTrue(Diagnostic.OUTLINE in initial.master(true))
    }
    @Test fun cornersAndAllLayersSurviveRestart(){
        for(corner in 0..4){
            val all=DebugOptions(DebugOptions.all,true,corner)
            assertEquals(all,DebugOptions.decode(all.encode()))
            assertTrue(all.graphics && all.text && all.needsFaces)
            assertEquals(Diagnostic.entries.size,Integer.bitCount(all.bits))
            assertFalse(all.master(false).needsFaces)
        }
    }
    @Test fun autoPlacementAccountsForPanZoomAndBothFaces(){
        val centered=Crop(0,0,400,300,.25f,.25f,.5f,.5f,.5f)
        val a=FaceBounds(.28f,.31f,.40f,.42f)
        val b=FaceBounds(.59f,.31f,.70f,.42f)
        fun choose(last:Int,faces:List<FaceBounds>)=clearCorner(last,400,300,150,92,8,20,centered,faces)
        assertEquals(1,choose(0,listOf(a)))
        assertEquals(2,choose(0,listOf(a,b)))
        assertEquals(3,choose(3,listOf(a,b)))
        assertEquals(3,choose(3,emptyList()))
        assertEquals(0,choose(0,listOf(FaceBounds(.01f,.03f,.20f,.15f))))
    }
    private fun face(x:Float)=FloatArray(956){if(it%2==0)x else .5f}.apply {
        this[468]=x-.10f;this[908]=x+.10f
        this[21]=.25f;this[305]=.75f
        this[66]=x-.07f;this[526]=x+.07f
    }
    @Test fun bothFacesHaveCurrentFrameDataAndEmptyFramesClearThem(){
        val pts=listOf(face(.25f),face(.75f))
        val sample=Sample(1,100,pts,analysisMs=19)
        val mesh=FaceMesh()
        assertTrue(mesh.update(sample,100,800,600,Look()))
        val debug=DebugOptions(DebugOptions.all,true)
        fun text(s:Sample,n:Int,skin:SkinMatte?=null)=DebugReport(
            s,130,mesh,n,800,600,skin,s.match!=null,30,true,true,true
        ).lines(debug).joinToString()
        val lines=text(sample,mesh.nf)
        for(part in listOf("检测 2","跟踪 2","478 点","#1","#2","160×300","19 ms","时差 30 ms","30 FPS","全部人脸"))
            assertTrue(lines,part in lines)
        val token=Any()
        val selected=sample.copy(faces=pts.take(1),match=RoleMatch(token,pts[0],.725f))
        assertTrue(mesh.update(selected,100,800,600,Look()))
        val positive=text(selected,mesh.nf,SkinMatte(token,108,direct(1)))
        assertTrue(positive,"检测 2" in positive && "跟踪 1" in positive && "0.725" in positive && "分割 22 ms" in positive)
        assertNull(mesh.visibleTracks[1])
        val missing=Sample(1,130,emptyList(),match=RoleMatch(null))
        assertFalse(mesh.update(missing,130,800,600,Look()))
        val empty=text(missing,mesh.nf)
        assertTrue("未匹配" in empty && "检测 0" in empty && "#" !in empty && "0.725" !in empty)
        assertTrue(mesh.visibleTracks.all{it==null})
    }
    @Test fun measurementFieldsDoNotInventResults(){
        val r=DebugReport(null,20,FaceMesh(),0,640,360,null,false,null,true,false,false)
        val text=r.lines(DebugOptions(Diagnostic.TIMING.bit,true)).joinToString()
        assertTrue("— FPS" in text && "分析 —" in text && "跟踪" !in text && "匹配" !in text)
        assertEquals(90,rollDegrees(0f,1f))
        assertEquals(-45,rollDegrees(1f,-1f))
    }
}
