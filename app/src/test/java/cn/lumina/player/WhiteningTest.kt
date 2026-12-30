package cn.lumina.player

import java.nio.ByteBuffer
import java.nio.FloatBuffer
import org.junit.Assert.*
import org.junit.Test

class WhiteningTest {
    @Test fun selectionIsIndependentOfEveryExistingSwitch(){
        for(flags in 0..1023){
            assertEquals(Whitening.NATURAL,Whitening.from(flags))
            for(tone in Whitening.entries){
                val chosen=tone.select(flags)
                assertEquals(tone,Whitening.from(chosen))
                assertEquals(flags,Whitening.NATURAL.select(chosen))
                for(switch in Enhancement.entries){
                    assertEquals(tone,Whitening.from(chosen xor switch.bit))
                    assertEquals(switch.enabled(flags),switch.enabled(chosen))
                }
            }
        }
    }

    private val size=256*256
    private val skin=ByteBuffer.wrap(ByteArray(size){-1})
    private val face=FloatBuffer.wrap(FloatArray(3*size){
        when(it%3){0->.6f;1->.2f;else->0f}
    })

    @Test fun maskedHueDoesNotConsumeInputsOrUseTheBackground(){
        val left=ByteBuffer.wrap(ByteArray(size){if(it%256<128)-1 else 0})
        val rgb=face.duplicate()
        for(i in 0 until size)if(i%256>=128)rgb.put(i*3+1,.44f)
        val a=Complexion.measure(rgb,left)
        assertEquals(2f/3,a.hue,.0001f)
        assertEquals(1f,a.confidence,0f)
        assertEquals(0,left.position())
        assertEquals(0,rgb.position())
        assertTrue(Complexion.measure(rgb,skin).hue<a.hue)
    }

    @Test fun rejectUnsupportedNeutralAndClippedSamples(){
        assertEquals(Complexion.NONE,Complexion.measure(face,ByteBuffer.allocate(size)))
        assertEquals(Complexion.NONE,Complexion.measure(FloatBuffer.allocate(size*3),skin))
        for(i in 0 until size)face.put(3*i,1f)
        assertEquals(Complexion.NONE,Complexion.measure(face,skin))
    }

    @Test fun smoothingRespectsTrackClockAndWeakMasks(){
        val token=Any()
        val first=SkinMatte(token,100,skin,complexion=Complexion(.75f,1f))
        val next=Complexion(.35f,1f)
        val update=next.filtered(first,token,200)
        assertTrue(update.hue in 0.69f..0.71f)
        assertEquals(update,next.filtered(first,token,200))
        assertEquals(next,next.filtered(first,Any(),200))
        for(time in listOf(50L,100L,521L))assertEquals(next,next.filtered(first,token,time))
        val weak=Complexion.NONE.filtered(first,token,200)
        assertEquals(.75f,weak.hue,0f)
        assertTrue(weak.confidence in 0.5f..0.7f)
        assertEquals(0f,first.weightAt(580),0f)
        assertEquals(0f,first.weightAt(99),0f)
    }
}
