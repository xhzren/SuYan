package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class StabilityTest {
    private val w=288
    private val h=480
    private fun face(cx:Float=.5f,scale:Float=1f):FloatArray {
        val p=FloatArray(956){if(it%2==0)cx else .5f}
        fun pt(i:Int,dx:Float,dy:Float){p[2*i]+=dx*scale;p[2*i+1]+=dy*scale}
        pt(33,-.115f,-.06f);pt(263,.115f,-.06f)
        pt(234,-.19f,0f);pt(454,.19f,0f)
        pt(10,0f,-.135f);pt(152,0f,.17f)
        return p
    }
    private fun patch(dx:Float=0f,dy:Float=0f,scale:Float=1f,blank:Boolean=false):Guide{
        val p=direct(w*h*4)
        for(y in 0 until h)for(x in 0 until w){
            val u=(x+.5f-w*.5f-dx)/scale;val v=(y+.5f-h*.5f-dy)/scale
            val l=if(blank)0 else (120+45*sin(.135f*u)+34*cos(.088f*v)+31*cos(.139f*(v-u))).toInt()
            p.put((y*w+x)*4+1,l.toByte())
        }
        return Guide.from(p,w,h)
    }
    @Test fun variableFramePacingNeverReorders(){
        val q=FrameTimeline()
        val actual=mutableListOf<Long>()
        for(ms in listOf(0L,33,50,117,134,134,166,215,248)){
            if(q.append(1_000_000_000L+ms*1_000_000L,ms,true))actual.add(q.target)
        }
        assertEquals(listOf(0L,0L,33L,50L,117L,134L,166L,215L),actual)
        q.drain()
        assertEquals(248L,q.target)
        q.append(1_281_000_000L,281,true)
        assertEquals(248L,q.target)
        q.reset();q.append(0,311,true)
        assertFalse(q.usePrevious)
        assertEquals(0L,q.target)
    }
    @Test fun delayedAndFutureResultsCannotCrossASeek(){
        val old=Sample(10,500,listOf(face()))
        val now=Sample(11,0,listOf(face(.25f)))
        val next=Sample(11,33,listOf(face(.30f)))
        assertNull(Results(old,null).forFrame(11,520))
        assertSame(now,Results(next,now).forFrame(11,25))
        assertSame(next,Results(next,now).forFrame(11,33))
        val m=FaceMesh()
        assertTrue(m.update(old,500,w,h,Look()))
        assertFalse(m.update(Sample(11,0,emptyList()),0,w,h,Look()))
        assertFalse(m.update(next,12,w,h,Look()))
    }
    @Test fun shortLossAndSmoothRelease(){
        val mesh=FaceMesh()
        val seen=Sample(2,0,listOf(face()))
        assertTrue(mesh.update(seen,0,w,h,Look()))
        for(t in listOf(33L,66L,99L)){
            assertTrue(mesh.update(Sample(2,t,emptyList()),t,w,h,Look()))
            assertEquals(1f,mesh.pose[13],0f)
        }
        val absent=Sample(2,132,emptyList())
        var prev=1f
        for(t in 132L..264L step 33){
            assertTrue(mesh.update(absent,t,w,h,Look()))
            val f=mesh.pose[13]
            assertTrue(f in 0f..prev && prev-f<.31f)
            prev=f
        }
        assertFalse(mesh.update(absent,300,w,h,Look()))
    }
    @Test fun stableSharingIncludesStillFacesAndStopsOnConfirmedEmpty(){
        val mesh=FaceMesh(requireFace=true)
        val source=patch()
        val seen=Sample(2,0,listOf(face()),guide=source)
        repeat(4){assertTrue(mesh.update(seen,0,w,h,Look(),source))}
        assertTrue(mesh.update(seen,67,w,h,Look(),patch(5f,-3f)))
        assertFalse(mesh.update(seen,99,w,h,Look(),patch(blank=true)))
        val absent=Sample(2,132,emptyList(),guide=source)
        assertFalse(mesh.update(absent,132,w,h,Look(),source))
        assertEquals(0,mesh.nf)
        assertFalse(mesh.update(absent,165,w,h,Look(),patch(5f,-3f)))
        assertTrue(mesh.update(seen.copy(time=198),198,w,h,Look(),source))
        assertFalse(mesh.update(seen.copy(epoch=3,time=0,faces=emptyList()),0,w,h,Look(),source))
    }
    @Test fun twoFacesOneMissAndOrderReversal(){
        val mesh=FaceMesh()
        fun update(t:Long,vararg faces:FloatArray){
            assertTrue(mesh.update(Sample(0,t,faces.toList()),t,w,h,Look()))
            assertEquals(2,mesh.nf)
            assertEquals(.50f*w,abs(mesh.pose[0]-mesh.pose[16]),.1f)
        }
        update(0,face(.25f),face(.75f))
        update(33,face(.75f))
        update(66,face(.75f),face(.25f))
    }
    @Test fun bordersIgnoreOneBadReading(){
        val mesh=FaceMesh()
        val rect=floatArrayOf(.125f,0f,.875f,1f)
        mesh.update(Sample(0,0,listOf(face()),rect),0,w,h,Look())
        for(i in 1..3){
            mesh.update(Sample(0,33L*i,listOf(face())),33L*i,w,h,Look())
            assertEquals(if(i==3)0f else .125f,mesh.content[0],0f)
        }
    }
    @Test fun zoomAndPanBetweenInferences(){
        val src=patch()
        val mesh=FaceMesh()
        val s=Sample(0,0,listOf(face()),guide=src)
        assertTrue(mesh.update(s,0,w,h,Look()))
        for(k in listOf(.84f,1.18f)){
            val dst=patch(9f,-6f,k)
            val est=Registration.fit(face(),src,dst)!!
            assertTrue(est.error<9)
            assertEquals(w*.5f+9,est.points[8]*w,1.9f)
            assertEquals(h*.5f-6,est.points[9]*h,1.9f)
            assertTrue(mesh.update(s,33,w,h,Look(),dst))
            assertEquals(.38f*w*k,mesh.pose[4],4f)
        }
        // A cut to black must not inherit a previous subject.
        assertFalse(mesh.update(s,66,w,h,Look(),patch(blank=true)))
    }
    @Test fun rejectUnexplainedWarpAndKeepPauseStable(){
        val mesh=FaceMesh()
        val ref=patch()
        mesh.update(Sample(1,0,listOf(face()),guide=ref),0,w,h,Look())
        val anomaly=Sample(1,33,listOf(face(scale=1.4f)),guide=patch())
        assertTrue(mesh.update(anomaly,33,w,h,Look()))
        assertEquals(.38f*w,mesh.pose[4],.01f)
        val pose=mesh.pose.copyOf()
        repeat(10){mesh.update(anomaly,33,w,h,Look())}
        assertArrayEquals(pose,mesh.pose,0f)
    }
    @Test fun registrationIgnoresCoveredPixelsOnBothSides(){
        val a=patch()
        val b=patch(9f,-6f)
        fun banner(g:Guide,y:Int):Guide{
            val mask=ByteArray(g.w*g.h){(-1).toByte()}
            for(j in y..y+5)for(i in 30..64){
                val k=j*g.w+i
                mask[k]=0
                g.pixels[k]=if(i%2==0)255.toByte() else 18
            }
            return g.withClearance(mask)
        }
        val estimate=Registration.fit(face(),banner(a,73),banner(b,81))!!
        assertEquals(w*.5f+9,estimate.points[8]*w,2f)
        assertEquals(h*.5f-6,estimate.points[9]*h,2f)
        val fullyCovered=a.withClearance(ByteArray(a.w*a.h))
        assertNull(Registration.fit(face(),fullyCovered,b))
        assertNull(Registration.fit(face(),b,fullyCovered))
    }
    @Test fun occludedLandmarkPrefersReliableMotionFromVisibleFeatures(){
        val grid=patch()
        val field=ByteArray(grid.w*grid.h){255.toByte()}
        field[grid.h/2*grid.w+grid.w/2]=0
        val g=grid.withClearance(field)
        val drift=face().apply{this[26]+=.035f}
        val tracker=Tracking(requireFace=true)
        tracker.resolve(Sample(1,0,listOf(face()),guide=patch()),0,w,h,null)
        val p=tracker.resolve(Sample(1,33,listOf(drift),guide=g),33,w,h,g).single().p
        assertEquals(.5f,p[26],.004f)
    }
    @Test fun outlineIsSeparateFromMakeupAndOnlyUsedForSharing(){
        val normal=FaceMesh()
        val shared=FaceMesh(requireFace=true)
        assertNull(normal.outline)
        assertTrue(shared.update(Sample(1,0,listOf(face(.25f),face(.75f))),0,w,h,Look()))
        assertEquals(2*36*9*5,shared.outline!!.remaining())
        assertFalse(shared.update(Sample(1,33,emptyList()),33,w,h,Look()))
        assertEquals(0,shared.outline.remaining())
    }
}
