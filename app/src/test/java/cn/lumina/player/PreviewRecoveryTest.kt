package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class PreviewRecoveryTest {
    @Test fun returningToTheAppWaitsForTheNewSurface(){
        val a=PreviewRecovery()
        assertFalse(a.presented(3))
        assertEquals(PreviewRecovery.Action.NONE,a.check(10000,0,false))
        a.attached(4,10000)
        assertFalse(a.presented(3))
        assertTrue(a.presented(4))
        assertFalse(a.presented(4))
        // A paused app can stay on the same picture indefinitely.
        assertEquals(PreviewRecovery.Action.NONE,a.check(100000,0,false))
    }
    @Test fun silentProducerRetriesOnceThenAllowsManualOrLateRecovery(){
        val a=PreviewRecovery()
        a.attached(5,100)
        assertEquals(PreviewRecovery.Action.NONE,a.check(2099,0,false))
        assertEquals(PreviewRecovery.Action.RECONNECT,a.check(2100,0,false))
        assertFalse(a.presented(5))
        assertEquals(PreviewRecovery.Action.NONE,a.check(5500,0,false))
        a.attached(6,5600)
        assertFalse(a.presented(5))
        assertEquals(PreviewRecovery.Action.SHOW_RETRY,a.check(7600,0,false))
        assertTrue(a.manual)
        repeat(10){assertEquals(PreviewRecovery.Action.NONE,a.check(10000L+it*500,0,false))}
        assertTrue(a.presented(6))
        assertFalse(a.manual)
    }
    @Test fun longDelayAndSlowRenderingDoNotDiscardAQueuedFrame(){
        val a=PreviewRecovery()
        a.attached(9,200)
        assertEquals(PreviewRecovery.Action.NONE,a.check(4199,MAX_DELAY,false))
        assertEquals(PreviewRecovery.Action.SHOW_RETRY,a.check(4200,MAX_DELAY,true))
        assertTrue(a.presented(9))
    }
    @Test fun layoutRebindAndAnotherSwitchCannotRevealOldOutput(){
        val a=PreviewRecovery()
        a.attached(12,200)
        a.attached(13,1900)
        assertFalse(a.presented(12))
        assertEquals(PreviewRecovery.Action.NONE,a.check(2300,0,false))
        val next=PreviewRecovery()
        next.attached(16,2500)
        assertFalse(next.presented(13))
        assertEquals(PreviewRecovery.Action.RECONNECT,next.check(4500,0,false))
        next.attached(18,4550)
        assertTrue(next.presented(18))
    }
}
