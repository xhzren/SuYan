package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class FaceMeshTest {
    private fun face(center:Float,scale:Float=1f) = FloatArray(956){if(it%2==0)center else .45f}.apply{
        this[234*2]=center-.13f*scale;this[454*2]=center+.13f*scale
        this[10*2+1]=.45f-.25f*scale;this[152*2+1]=.45f+.25f*scale
        this[33*2]=center-.095f*scale;this[263*2]=center+.095f*scale
    }
    @Test fun multiFaceAndStaleSamples(){
        val mesh=FaceMesh()
        val s=Sample(0,400,listOf(face(.2f),face(.7f)))
        assertTrue(mesh.update(s,415,1280,720,Look()))
        assertEquals(2,mesh.nf)
        assertTrue(mesh.fill.hasRemaining() && mesh.cut.hasRemaining())
        assertEquals(360f,mesh.faceHeight,.001f)
        assertEquals(1f,mesh.pose[2],.0001f)
        assertTrue(mesh.pose[6]>0f && mesh.pose[22]>0f)
        assertFalse(mesh.update(s,700,1280,720,Look()))
        assertFalse(mesh.update(Sample(1,0,emptyList()),0,1280,720,Look()))
    }
    @Test fun lidsTrackBothFacesAndRecomputeOnPausedPresetSwitch(){
        val open=face(.25f).apply{
            this[133*2]=.205f
            this[145*2+1]=.46f
            this[159*2+1]=.44f
        }
        val closed=face(.75f)
        val sample=Sample(1,0,listOf(open,closed))
        // 40px wide eye, 4px on either side of its centre. Other eyes closed.
        val expected=FloatArray(16)
        expected[1]=.1f;expected[3]=-.1f
        for(name in listOf("幼态","经典","高级")){
            val mesh=FaceMesh()
            assertTrue(mesh.update(sample,0,800,400,Look.looks.getValue("童真")))
            assertTrue(mesh.update(sample,0,800,400,Look.looks.getValue(name)))
            assertEquals(2,mesh.nf)
            assertArrayEquals(name,expected,mesh.lids,.00001f)
        }
    }

    @Test fun controlsStartNeutralWhenZero(){
        val m=FaceMesh()
        val look=Look.from(FloatArray(8))
        m.update(Sample(1,0,listOf(face(.5f))),0,720,1280,look)
        for(i in listOf(6,7,12))assertEquals(0f,m.pose[i],0f)
        assertEquals(.8f,look.edit(0,.8f).smooth,0f)
        assertEquals(0f,look.smooth,0f)
        assertEquals(Look(),Look.looks[Look.defaultName])
        Look.looks.values.forEach{look->look.values().forEachIndexed{i,v->assertEquals(v,Knob.entries[i].clamp(v),0f)}}
    }
    @Test fun tinyAndInvalidDetections(){
        val mesh=FaceMesh()
        for(a in listOf(FloatArray(956),FloatArray(30),face(.5f).apply{this[9]=Float.NaN})){
            assertFalse(mesh.update(Sample(0,0,listOf(a)),0,1920,1080,Look()))
        }
    }
    @Test fun sameNoseFastZoomAndDuplicate(){
        val mesh=FaceMesh()
        mesh.update(Sample(0,0,listOf(face(.5f))),0,480,800,Look())
        mesh.update(Sample(0,33,listOf(face(.5f,1.5f),face(.501f))),33,480,800,Look())
        assertEquals(1,mesh.nf)
        assertEquals(600f,mesh.faceHeight,.1f)
        mesh.update(Sample(1,0,listOf(face(.5f))),0,480,800,Look())
        assertEquals(400f,mesh.faceHeight,.1f)
    }
    @Test fun symmetricBordersOnly(){
        val pixels=direct(288*480*4)
        for(y in 0 until 480)for(x in 36 until 252)pixels.put(4*(y*288+x),120.toByte())
        assertArrayEquals(floatArrayOf(.125f,0f,.875f,1f),contentRect(pixels,288,480),.001f)
        for(y in 0 until 480)pixels.put(4*y*288,120.toByte())
        assertArrayEquals(floatArrayOf(0f,0f,1f,1f),contentRect(pixels,288,480),.001f)
    }
}
