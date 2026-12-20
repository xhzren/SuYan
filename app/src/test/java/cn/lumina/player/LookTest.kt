package cn.lumina.player

import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class LookTest {
    private val native=Look.looks.getValue("原生")

    @Test fun nativeAtFullStrength(){
        val recorded=mapOf("磨皮" to 30,"美白" to 50,"瘦脸" to 0,"小脸" to 0,"窄脸" to 0,
            "瘦颧骨" to 20,"下颌" to 20,"小头" to 40,"额头" to -25,"法令纹" to 30,
            "大眼" to 20,"瞳孔大小" to 0,"眼睑下至" to 10,"黑眼圈" to 35,"瘦鼻" to 15,
            "鼻翼" to 10,"鼻梁" to 10,"微笑" to 5,"嘴形" to 0,"嘴巴位置" to 10,
            "嘴巴宽度" to -5,"丰上唇" to 10,"白牙" to 20,"豆沙粉" to 50,"眼妆" to 0,"立体" to 0)
        val actual=Controls(native).effective.values()
        assertEquals(recorded.keys.size,Knob.entries.count{it.label in recorded})
        Knob.entries.forEach{
            assertEquals(it.label,recorded[it.label]?:0,(actual[it.ordinal]*100).roundToInt())
        }
    }

    @Test fun intensityNeverMutatesDefaults(){
        val full=native.values()
        assertEquals(native,Look.from(full,true))
        assertTrue(native.edit(0,.5f).nativeCurve)
        assertFalse(Look().nativeCurve)
        assertTrue(native.scaled(0).values().all{it==0f})
        assertArrayEquals(FloatArray(full.size){full[it]*.5f},native.scaled(50).values(),.00001f)
        assertEquals(-.25f,full[Knob.FOREHEAD.ordinal],0f)
        assertEquals(-.5f,native.edit(Knob.FOREHEAD.ordinal,-1f).values()[Knob.FOREHEAD.ordinal],0f)
        assertEquals(-.25f,native.uniforms[Knob.FOREHEAD.ordinal-8],0f)
        assertEquals(24,native.uniforms.size)
    }

    @Test fun controlsAreReachableAndLegacySettingsRemainValid(){
        val keys=Knob.sections.values.flatten()
        assertEquals(Knob.entries.size,keys.size)
        assertEquals(Knob.entries.toSet(),keys.toSet())
        assertTrue(Knob.sections.values.all{it.size<=8})
        val old=floatArrayOf(.5f,.3f,.1f,.4f,.8f,.95f,.38f,.1f)
        assertArrayEquals(old,Look.from(old).values().copyOf(8),0f)
        assertFalse(Look.from(old).extended)
        assertEquals(0f,Look.from(floatArrayOf(Float.NaN)).smooth,0f)
    }

    @Test fun interpolationAndSplitNeverMixFrames(){
        val enabled=Controls(native,motion=true,split=true)
        assertTrue(enabled.compare)
        assertFalse(enabled.interpolate)
        assertTrue(enabled.copy(split=false).interpolate)
        assertFalse(enabled.copy(on=false).compare)
        assertFalse(enabled.copy(original=true).compare)
    }
}
