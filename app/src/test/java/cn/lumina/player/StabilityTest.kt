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
    @Test fun stableFaceDoesNotDependOnGraphicCandidates(){
        val ordinary=FaceMesh()
        val shared=FaceMesh(requireFace=true)
        val ref=patch()
        for(i in 0..20){
            val pts=33L*i
            val sample=Sample(1,pts,listOf(face(.5f+.001f*i)),guide=ref)
            assertTrue(ordinary.update(sample,pts,w,h,Look(),ref))
            assertTrue(shared.update(sample,pts,w,h,Look(),ref))
            assertArrayEquals(ordinary.pose,shared.pose,0f)
            assertArrayEquals(ordinary.eyes,shared.eyes,0f)
            assertEquals(ordinary.fill,shared.fill)
        }
    }
    @Test fun sparseSharingStaysValidBetweenDetections(){
        val mesh=FaceMesh(requireFace=true)
        val sample=Sample(1,0,listOf(face()),guide=patch())
        for(i in 0..3){
            assertTrue(mesh.update(sample,i*33L,w,h,Look(),patch(2f*i,-1f*i)))
            assertEquals(1f,mesh.pose[13],0f)
        }
        assertFalse(mesh.update(Sample(1,132,emptyList()),132,w,h,Look()))
    }

    @Test fun sharedContourDampsWidthAndYawButFollowsTranslation(){
        val display=SharedMotion()
        val first=Track(face(),0,null,1f,1f)
        val turn=first.copy(p=face(.55f,.87f),seen=33,angleGain=.23f)
        display.frame(1,0,listOf(first),w,h)
        val now=display.frame(1,33,listOf(turn),w,h).single()
        val width=now.p[908]-now.p[468]
        assertTrue(width in .36f..0.38f)
        assertTrue(now.angleGain in .92f..0.99f)
        assertEquals(.55f,(now.p[66]+now.p[526])*.5f,.0001f)
        assertArrayEquals(face(.55f,.87f),turn.p,0f)
        repeat(8){
            val repaint=display.frame(1,33,listOf(turn),w,h).single()
            assertArrayEquals(now.p,repaint.p,0f)
            assertEquals(now.angleGain,repaint.angleGain,0f)
        }
        val settled=display.frame(1,66,listOf(turn),w,h).single()
        assertTrue(settled.angleGain<now.angleGain)
    }

    @Test fun sharedMotionCannotCrossSubjectsRestartsOrEmptyFrames(){
        val display=SharedMotion()
        val left=Track(face(.26f),0,null,.8f,1f)
        val right=Track(face(.74f),0,null,.2f,1f)
        display.frame(1,0,listOf(left,right),w,h)
        val swapped=display.frame(1,33,listOf(right,left),w,h)
        assertEquals(.2f,swapped[0].angleGain,0f)
        assertEquals(.8f,swapped[1].angleGain,0f)
        val fresh=Track(face(.26f),66,null,.1f,1f)
        assertSame(fresh,display.frame(1,66,listOf(fresh),w,h).single())
        assertTrue(display.frame(1,99,emptyList(),w,h).isEmpty())
        assertSame(fresh,display.frame(1,132,listOf(fresh),w,h).single())
        assertSame(fresh,display.frame(2,165,listOf(fresh),w,h).single())
        assertSame(fresh,display.frame(2,400,listOf(fresh),w,h).single())
    }

    @Test fun sharedReacquisitionDoesNotJumpOnEveryOtherFrame(){
        val mesh=FaceMesh(requireFace=true)
        val ref=patch()
        assertFalse(mesh.update(Sample(1,0,emptyList(),guide=ref),0,w,h,Look()))
        var sample=Sample(1,33,listOf(face()),guide=ref)
        var last=0f
        for(i in 1..15){
            val time=i*33L
            if(i%2!=0)sample=sample.copy(time=time)
            assertTrue(mesh.update(sample,time,w,h,Look(),ref))
            val strength=mesh.pose[13]
            assertTrue(strength>=last && strength-last<=.101f)
            last=strength
        }
        assertEquals(1f,last,0f)
        assertFalse(mesh.update(Sample(1,550,emptyList(),guide=ref),550,w,h,Look()))
    }

    @Test fun coherentZoomIsNotTreatedAsAJawJump(){
        val shared=SharedMotion()
        val old=Track(face(),0,null,1f,1f)
        shared.frame(1,0,listOf(old),w,h)
        val zoom=old.copy(p=face(scale=.8f),seen=33)
        val now=shared.frame(1,33,listOf(zoom),w,h).single()
        assertEquals(.38f*.8f,now.p[908]-now.p[468],.001f)
        val noisy=shared.frame(1,33,listOf(zoom.copy(strength=.65f)),w,h).single()
        assertTrue(noisy.p[908]-noisy.p[468]>.35f)
    }

    @Test fun repeatedPixelsCannotRewindRecovery(){
        val mesh=FaceMesh(requireFace=true)
        val ref=patch()
        mesh.update(Sample(1,0,emptyList(),guide=ref),0,w,h,Look())
        val first=Sample(1,33,listOf(face()),guide=ref)
        mesh.update(first,33,w,h,Look())
        val next=first.copy(time=99)
        mesh.update(next,99,w,h,Look())
        val before=mesh.pose[13]
        mesh.update(next,99,w,h,Look(),ref,132)
        val after=mesh.pose[13]
        assertTrue(after>before && after-before<=.101f)
        mesh.update(next,99,w,h,Look(),ref,132)
        assertEquals(after,mesh.pose[13],0f)
    }
}
