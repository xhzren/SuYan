package cn.lumina.player

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class WhiteningMotionTest {
    private val missing=Complexion.NONE
    private val warm=Complexion(.81f,1f)
    private val cool=Complexion(.43f,1f)
    private val motion=WhiteningMotion()
    private val mesh=FaceMesh().apply{nf=1;pose[13]=1f}
    private val face=FloatArray(956){.5f}.apply{
        this[468]=.30f;this[908]=.70f
        this[20]=.25f;this[304]=.75f
    }
    private fun sample(t:Long)=Sample(1,t,listOf(face))
    private fun tick(t:Long,valid:Boolean=true,s:Sample=sample(t),a:Complexion=warm,b:Complexion=missing)=
        motion.frame(s,t,s.guide,mesh,valid,a,b)

    @Test fun shortOpticalHoldsDoNotPulseAndLongLossCannotReviveColour(){
        assertEquals(1f,tick(0).gain,0f)
        fun hold(t:Long)=tick(t,s=sample(t).copy(faces=emptyList())).gain
        for(t in 40L..160L step 40)assertEquals(1f,hold(t),0f)
        assertTrue(hold(240) in .70f.. .80f)
        assertTrue(hold(360) in .20f.. .35f)
        assertEquals(0f,hold(440),0f)
        assertEquals(0f,hold(460),0f)
        assertEquals(WhiteFrame.OFF,tick(480,false))
    }

    @Test fun oneWeakReturnCannotTurnOnTheFullFrame(){
        tick(0,false)
        mesh.pose[13]=.3f
        val first=tick(40)
        assertTrue(first.gain in .01f.. .07f)
        assertEquals(first,tick(80))
        assertEquals(WhiteFrame.OFF,tick(120,false))
        mesh.pose[13]=1f
        var gain=0f
        for(t in 160L..560L step 40){
            val next=tick(t)
            assertTrue(next.gain>=gain && next.gain-gain<=.101f)
            repeat(8){assertEquals(next,tick(t))}
            gain=next.gain
        }
        assertEquals(1f,gain,0f)
    }

    @Test fun recoveryUsesElapsedVideoTimeAndNotDisplayRate(){
        for(step in listOf(10L,20L,40L,100L,200L)){
            motion.reset()
            tick(0,false)
            for(t in step..400L step step){
                assertEquals(t/400f,tick(t).gain,.00001f)
            }
        }
    }

    @Test fun aLateAnalysisReplacesAPausedFrameWithoutAdvancingTheFilter(){
        tick(0)
        val expected=tick(35,a=cool)
        tick(35,false)
        assertEquals(expected,tick(35,a=cool))
        val next=tick(70,a=cool)
        motion.reset()
        tick(0)
        tick(35,a=cool)
        assertEquals(next,tick(70,a=cool))
    }

    @Test fun sceneSeekAndRoleChangeForgetAllColourHistory(){
        tick(0)
        val wanted=WhiteFrame(1f,cool,missing)
        assertEquals(wanted,tick(50,s=sample(50).copy(epoch=2),a=cool))
        tick(300)
        assertEquals(wanted,tick(220,a=cool))
        tick(250)
        assertEquals(wanted,tick(580,a=cool))
        val role=RoleMatch(Any())
        assertEquals(warm,tick(600,s=sample(600).copy(match=role)).first)
        assertEquals(WhiteFrame.OFF,tick(620,s=sample(620).copy(match=RoleMatch(null))))
        assertEquals(wanted,tick(660,s=sample(660).copy(match=RoleMatch(Any())),a=cool))
        assertEquals(WhiteFrame.OFF,tick(680,s=sample(700)))
    }

    @Test fun swappingFacesOrMissingOneMaskDoesNotChangeTheOtherColour(){
        mesh.nf=2;mesh.pose[13]=.1f;mesh.pose[29]=1f
        val both=WhiteFrame(1f,warm,cool)
        assertEquals(both,tick(0,b=cool))
        assertEquals(both,tick(40,a=cool,b=warm))
        val dropped=tick(80,a=cool)
        assertEquals(cool,dropped.second)
        assertEquals(1f,dropped.gain,0f)
        assertTrue(dropped.first.confidence in .84f.. .90f)
        assertEquals(warm.hue,dropped.first.hue,0f)
        val again=tick(120,b=cool)
        assertTrue(again.first.confidence>dropped.first.confidence)
        assertEquals(again,tick(120,b=cool))
    }

    @Test fun hueAndConfidenceChangesAreBoundedEvenOnSlotReplacement(){
        tick(0)
        val x=tick(40,a=Complexion(.57f,.4f)).first
        assertTrue(x.confidence in .84f.. .88f)
        assertTrue(x.hue in .79f.. .81f)
        for(t in 80L..1600L step 40)tick(t,a=missing)
        assertEquals(missing,tick(1640,a=missing).first)
        motion.reset()
        assertEquals(WhiteFrame(1f,cool,missing),tick(1680,a=cool))
    }

    private fun image(flat:Boolean=false):Guide {
        val data=ByteBuffer.allocate(240*240*4)
        for(y in 0 until 240)for(x in 0 until 240){
            val value=if(flat)119 else 60+((x/9*43+y/12*17)%150)
            data.put(4*(240*y+x)+1,value.toByte())
        }
        return Guide.video(data,240,240)
    }

    @Test fun onlyAFreshVerifiedCurrentPatchCanKeepColourWithoutAMesh(){
        val ref=image()
        val s=sample(0).copy(guide=ref)
        fun test(t:Long,target:Guide?,snapshot:Sample=s):Float{
            motion.reset()
            tick(0,s=snapshot)
            return motion.frame(snapshot,t,target,mesh,false,missing,missing).gain
        }
        assertEquals(1f,test(33,image()),0f)
        assertEquals(0f,test(33,image(true)),0f)
        assertEquals(0f,test(33,null),0f)
        assertEquals(0f,test(0,ref),0f)
        assertEquals(0f,test(91,ref),0f)
        assertEquals(0f,test(33,ref,s.copy(match=RoleMatch(Any()))),0f)
        assertEquals(0f,test(33,ref,s.copy(faces=emptyList())),0f)
        tick(40)
        assertEquals(0f,motion.frame(s.copy(epoch=7),66,ref,mesh,false,warm,cool).gain,0f)
    }

    @Test fun noFutureOrExpiredMaskCanContributeAColourReference(){
        val matte=SkinMatte(Any(),20,ByteBuffer.allocate(0),complexion=warm)
        assertEquals(0f,matte.whiteHint(19).confidence,0f)
        assertEquals(warm,matte.whiteHint(100))
        assertEquals(.5f,matte.whiteHint(400).confidence,0f)
        assertEquals(0f,matte.whiteHint(500).confidence,0f)
    }
}
