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

    private val frozen=Look.looks.getValue("冻龄")

    @Test fun frozenMatchesRecordingAndLeavesUnspecifiedControlsOff(){
        assertEquals(listOf("高级","原生","冻龄","幼态","精致"),Look.looks.keys.toList())
        val recorded=mapOf("磨皮" to 90,"美白" to 60,"自然瘦脸" to 40,"小脸" to 0,"窄脸" to 0,
            "瘦颧骨" to 20,"下颌" to 20,"小头" to 35,"额头" to 0,"法令纹" to 40,
            "大眼" to 50,"瞳孔大小" to 5,"眼睑下至" to 10,"黑眼圈" to 90,"瘦鼻" to 45,
            "鼻翼" to 20,"鼻梁" to 10,"微笑" to 10,"嘴形" to 5,"嘴巴位置" to 15,
            "嘴巴宽度" to -20,"丰上唇" to 20,"白牙" to 20,"西柚色" to 50,
            "日常腮红" to 40,"经典眼妆" to 45,"减龄立体" to 60)
        val values=Controls(frozen).effective.values()
        val actual=Knob.entries.associate{frozen.finish.label(it) to (values[it.ordinal]*100).roundToInt()}
        assertEquals(recorded+mapOf("红润" to 0,"唇色" to 0,"清晰" to 0),actual)
        assertEquals("豆沙粉",native.finish.label(Knob.ROSE))
    }

    private val youth=Look.looks.getValue("幼态")

    @Test fun youthMatchesAllVisibleSlidersAndKeepsHiddenOnesOff(){
        val expected=mapOf("磨皮" to 60,"美白" to 60,"自然瘦脸" to 60,"小脸" to 30,"窄脸" to 0,
            "瘦颧骨" to 10,"下颌" to 10,"小头" to 60,"额头" to 0,"法令纹" to 30,
            "大眼" to 45,"瞳孔大小" to 5,"眼睑下至" to 15,"黑眼圈" to 50,"瘦鼻" to 15,
            "鼻翼" to 10,"鼻梁" to 10,"微笑" to 20,"嘴形" to 0,"嘴巴位置" to 20,
            "嘴巴宽度" to -10,"丰上唇" to 10,"白牙" to 20,"西柚色" to 50,
            "韩漫眼妆" to 60,"减龄立体" to 40)
        val values=Controls(youth).effective.values()
        val actual=Knob.entries.associate{youth.finish.label(it) to (values[it.ordinal]*100).roundToInt()}
        assertEquals(expected+mapOf("腮红" to 0,"红润" to 0,"唇色" to 0,"清晰" to 0),actual)
    }

    @Test fun youthCustomMakeupSurvivesRestartAndScalesWithoutChangingPalette(){
        val edited=youth.edit(Knob.SHADOW.ordinal,.33f)
        val saved=mutableMapOf<String,Any>("preset" to "自定","finish" to edited.finish.name)
        edited.values().forEachIndexed{i,v->saved["v"+i]=v}
        val restored=Look.restore(saved)
        assertEquals("自定" to edited,restored)
        val half=Controls(restored.second,amount=50).effective
        assertEquals("韩漫眼妆",half.finish.label(Knob.SHADOW))
        assertArrayEquals(floatArrayOf(.165f,.20f,0f,2f),half.uniforms.copyOfRange(20,24),.00001f)
        assertEquals(-.05f,half.uniforms[Knob.WIDTH.ordinal-8],.00001f)
        assertFalse(youth.scaled(0).extended)
        assertTrue(youth.scaled(0).values().all{it==0f})
        assertEquals(.60f,youth.values()[Knob.SHADOW.ordinal],0f)
    }

    @Test fun finishIsExclusiveAndItsStrengthScalesWithTheSliders(){
        for((name,look) in Look.looks){
            val u=look.uniforms
            assertEquals(if(name=="原生")1f else 0f,u[22],0f)
            assertEquals(when(name){"冻龄"->1f;"幼态"->2f;else->0f},u[23],0f)
            assertEquals(name to look,Look.restore(mapOf("preset" to name,"finish" to "FROZEN")))
        }
        val half=frozen.scaled(50)
        assertEquals(Finish.FROZEN,half.finish)
        assertArrayEquals(floatArrayOf(.225f,.3f,0f,1f),half.uniforms.copyOfRange(20,24),.00001f)
        assertEquals(-.10f,half.uniforms[Knob.WIDTH.ordinal-8],.00001f)
        assertFalse(frozen.scaled(0).extended)
        assertTrue(frozen.scaled(0).values().all{it==0f})
        assertEquals(.90f,frozen.smooth,0f)
    }

    @Test fun customFinishAndNegativeSlidersSurviveRestoration(){
        val edited=frozen.edit(Knob.WIDTH.ordinal,-.33f)
        val prefs=mutableMapOf<String,Any>("preset" to "自定","finish" to edited.finish.name)
        edited.values().forEachIndexed{i,v->prefs["v"+i]=v}
        val restored=Look.restore(prefs)
        assertEquals("自定" to edited,restored)
        assertEquals("西柚色",restored.second.finish.label(Knob.ROSE))
        val legacy=mapOf("preset" to "自定","nativeCurve" to true,"v13" to -.29f)
        val original=Look.restore(legacy).second
        assertEquals(Finish.NATIVE,original.finish)
        assertEquals(-.29f,original.values()[Knob.FOREHEAD.ordinal],0f)
    }

    @Test fun retiredPresetsKeepOnlyTheirSavedSliders(){
        val sliders=FloatArray(8){it*.10f}
        for(name in listOf("自然","清透","暖颜")){
            val prefs=mutableMapOf<String,Any>("preset" to name,"lookVersion" to 3)
            assertEquals("高级",Look.restore(prefs).first)
            sliders.forEachIndexed{i,v->prefs["v"+i]=v}
            assertEquals("自定" to Look.from(sliders),Look.restore(prefs))
            prefs.remove("lookVersion")
            assertEquals("高级",Look.restore(prefs).first)
        }
        assertEquals("高级",Look.restore(emptyMap<String,Any>()).first)
    }

    @Test fun intensityNeverMutatesDefaults(){
        val full=native.values()
        assertEquals(native,Look.from(full,Finish.NATIVE))
        assertEquals(Finish.NATIVE,native.edit(0,.5f).finish)
        assertEquals(Finish.STANDARD,Look().finish)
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
