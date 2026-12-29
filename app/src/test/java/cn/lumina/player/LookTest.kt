package cn.lumina.player

import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class LookTest {
    private val native=Look.looks.getValue("原生")

    @Test fun whiteningIsolationExcludesEveryOtherControl(){
        val only=Look.from(floatArrayOf(0f,1f))
        assertTrue(only.whiteningOnly)
        assertTrue(only.scaled(25).whiteningOnly)
        assertFalse(only.scaled(0).whiteningOnly)
        for(key in Knob.entries.filterNot{it==Knob.LIGHT}){
            val slot=MakeupSlot.forKnob(key)
            val mixed=if(slot!=null)only.withStyle(slot.options.first{it.code>0},1)
                else only.edit(key.ordinal,.01f)
            assertFalse(key.name,mixed.whiteningOnly)
        }
        for(look in Look.looks.values)assertFalse(look.whiteningOnly)
    }

    @Test fun nativeAtFullStrength(){
        val recorded=mapOf("磨皮" to 30,"美白" to 50,"瘦脸" to 0,"小脸" to 0,"窄脸" to 0,
            "瘦颧骨" to 20,"下颌" to 20,"小头" to 40,"额头" to -25,"法令纹" to 30,
            "大眼" to 20,"瞳孔大小" to 0,"眼睑下至" to 10,"黑眼圈" to 35,"瘦鼻" to 15,
            "鼻翼" to 10,"鼻梁" to 10,"微笑" to 5,"嘴形" to 0,"嘴巴位置" to 10,
            "嘴巴宽度" to -5,"丰上唇" to 10,"白牙" to 20,"豆沙粉" to 0,"眼妆" to 0,"立体" to 0)
        val actual=Controls(native).effective.values()
        assertEquals(recorded.keys.size,Knob.entries.count{it.label in recorded})
        Knob.entries.forEach{
            assertEquals(it.label,recorded[it.label]?:0,(actual[it.ordinal]*100).roundToInt())
        }
    }

    private val frozen=Look.looks.getValue("冻龄")

    @Test fun frozenMatchesRecordingAndLeavesUnspecifiedControlsOff(){
        val recorded=mapOf("磨皮" to 90,"美白" to 60,"自然瘦脸" to 40,"小脸" to 0,"窄脸" to 0,
            "瘦颧骨" to 20,"下颌" to 20,"小头" to 35,"额头" to 0,"法令纹" to 40,
            "大眼" to 50,"瞳孔大小" to 5,"眼睑下至" to 10,"黑眼圈" to 90,"瘦鼻" to 45,
            "鼻翼" to 20,"鼻梁" to 10,"微笑" to 10,"嘴形" to 5,"嘴巴位置" to 15,
            "嘴巴宽度" to -20,"丰上唇" to 20,"白牙" to 20,"西柚色" to 50,
            "日常腮红" to 40,"经典眼妆" to 45,"减龄立体" to 60)
        val values=Controls(frozen).effective.values()
        val actual=Knob.entries.associate{frozen.label(it) to (values[it.ordinal]*100).roundToInt()}
        assertEquals(recorded+mapOf("红润" to 0,"唇色" to 0,"清晰" to 0),actual)
    }

    @Test fun nativeAndRefinedStartWithSlimmingAndMakeupOff(){
        for(look in listOf(native,Look.looks.getValue("精致"))){
            assertEquals(0f,look.slim,0f)
            assertEquals(Makeup(),look.makeup)
            for(slot in MakeupSlot.entries)assertEquals(0f,look.strength(slot.knob),0f)
        }
    }

    private val youth=Look.looks.getValue("幼态")

    @Test fun youthDefaultsIncludeFrostBlush(){
        val expected=mapOf("磨皮" to 60,"美白" to 60,"自然瘦脸" to 60,"小脸" to 30,"窄脸" to 0,
            "瘦颧骨" to 10,"下颌" to 10,"小头" to 60,"额头" to 0,"法令纹" to 30,
            "大眼" to 45,"瞳孔大小" to 5,"眼睑下至" to 15,"黑眼圈" to 50,"瘦鼻" to 15,
            "鼻翼" to 10,"鼻梁" to 10,"微笑" to 20,"嘴形" to 0,"嘴巴位置" to 20,
            "嘴巴宽度" to -10,"丰上唇" to 10,"白牙" to 20,"西柚色" to 50,
            "冻伤腮红" to 70,"韩漫眼妆" to 60,"减龄立体" to 40)
        val values=Controls(youth).effective.values()
        val actual=Knob.entries.associate{youth.label(it) to (values[it.ordinal]*100).roundToInt()}
        assertEquals(expected+mapOf("红润" to 0,"唇色" to 0,"清晰" to 0),actual)
    }

    @Test fun youthCustomMakeupSurvivesRestartAndScalesWithoutChangingPalette(){
        val edited=youth.edit(Knob.SHADOW.ordinal,.33f)
        val saved=mutableMapOf<String,Any>("preset" to "自定","finish" to edited.finish.name)
        edited.values().forEachIndexed{i,v->saved["v"+i]=v}
        val restored=Look.restore(saved)
        assertEquals("自定" to edited,restored)
        val half=Controls(restored.second,amount=50).effective
        assertEquals("韩漫眼妆",half.label(Knob.SHADOW))
        assertArrayEquals(floatArrayOf(.165f,.20f,0f,2f),half.uniforms.copyOfRange(20,24),.00001f)
        assertEquals(-.05f,half.uniforms[Knob.WIDTH.ordinal-8],.00001f)
        assertFalse(youth.scaled(0).extended)
        assertTrue(youth.scaled(0).values().all{it==0f})
        assertEquals(.60f,youth.values()[Knob.SHADOW.ordinal],0f)
    }

    private fun checkRecording(name:String,expected:Map<String,Int>){
        val look=Look.looks.getValue(name)
        val values=Controls(look).effective.values()
        val actual=Knob.entries.associate{look.label(it) to (values[it.ordinal]*100).roundToInt()}
        assertEquals(27,expected.size)
        assertEquals(expected+mapOf("红润" to 0,"唇色" to 0,"清晰" to 0),actual)
    }

    @Test fun innocentLeavesSlimmingBlushAndEyeMakeupOff(){
        checkRecording("童真",mapOf("磨皮" to 30,"美白" to 70,"瘦脸" to 0,"小脸" to 0,"窄脸" to 0,
            "瘦颧骨" to 0,"下颌" to 0,"小头" to 20,"额头" to 0,"法令纹" to 30,
            "大眼" to 40,"瞳孔大小" to 5,"眼睑下至" to 10,"黑眼圈" to 50,"瘦鼻" to 30,
            "鼻翼" to 10,"鼻梁" to 0,"微笑" to 0,"嘴形" to 0,"嘴巴位置" to 0,
            "嘴巴宽度" to 0,"丰上唇" to 0,"白牙" to 20,"珊瑚色" to 15,
            "腮红" to 0,"眼妆" to 0,"自然立体" to 30))
    }

    @Test fun classicMatchesRecording(){
        checkRecording("经典",mapOf("磨皮" to 60,"美白" to 40,"自然瘦脸" to 35,"小脸" to 0,"窄脸" to 0,
            "瘦颧骨" to 20,"下颌" to 10,"小头" to 50,"额头" to 0,"法令纹" to 30,
            "大眼" to 30,"瞳孔大小" to 5,"眼睑下至" to 10,"黑眼圈" to 50,"瘦鼻" to 30,
            "鼻翼" to 10,"鼻梁" to 10,"微笑" to 5,"嘴形" to 0,"嘴巴位置" to 10,
            "嘴巴宽度" to -5,"丰上唇" to 5,"白牙" to 20,"珊瑚色" to 40,
            "日常腮红" to 20,"韩漫眼妆" to 20,"自然立体" to 40))
    }

    @Test fun advancedReplacesTheDefaultAndSavedPreset(){
        checkRecording("高级",mapOf("磨皮" to 60,"美白" to 20,"自然瘦脸" to 40,"小脸" to 0,"窄脸" to 20,
            "瘦颧骨" to 20,"下颌" to 0,"小头" to 30,"额头" to 0,"法令纹" to 30,
            "大眼" to 0,"瞳孔大小" to 0,"眼睑下至" to 0,"黑眼圈" to 50,"瘦鼻" to 30,
            "鼻翼" to 15,"鼻梁" to 10,"微笑" to 0,"嘴形" to 0,"嘴巴位置" to 10,
            "嘴巴宽度" to 0,"丰上唇" to 0,"白牙" to 20,"复古红" to 20,
            "知性腮红" to 70,"美拉德眼妆" to 45,"V脸立体" to 40))
        val old=mapOf("preset" to "高级","lookVersion" to 4,"v0" to .94f,"finish" to "STANDARD")
        assertEquals("高级" to Look(),Look.restore(old))
        assertEquals("高级" to Look(),Look.restore(emptyMap<String,Any>()))
    }

    @Test fun oldCustomSlidersDoNotInheritNewAdvancedMakeup(){
        val old=mapOf("preset" to "自定","lookVersion" to 4,"v0" to .65f,"finish" to "STANDARD")
        val look=Look.restore(old).second
        assertEquals(Finish.STANDARD,look.finish)
        assertFalse(look.extended)
        assertEquals(.65f,look.smooth,0f)
        assertEquals(.71f,look.eyes,0f)
    }

    @Test fun newPalettesSurviveEditsScalingAndRestart(){
        for(name in listOf("高级","童真","经典")){
            val edited=Look.looks.getValue(name).edit(Knob.WIDTH.ordinal,-.19f)
            val saved=mutableMapOf<String,Any>("preset" to "自定","finish" to edited.finish.name)
            edited.values().forEachIndexed{i,v->saved["v"+i]=v}
            assertEquals("自定" to edited,Look.restore(saved))
            val half=edited.scaled(50)
            assertEquals(edited.uniforms[23],half.uniforms[23],0f)
            assertEquals(edited.finish,half.finish)
            assertArrayEquals(edited.values().map{it*.5f}.toFloatArray(),half.values(),.00001f)
            assertFalse(edited.scaled(0).extended)
        }
    }

    @Test fun finishIsExclusiveAndItsStrengthScalesWithTheSliders(){
        val palettes=linkedMapOf("高级" to 5f,"童真" to 3f,"经典" to 4f,"原生" to 0f,
            "冻龄" to 1f,"幼态" to 2f,"精致" to 0f)
        assertEquals(palettes.keys.toList(),Look.looks.keys.toList())
        for((name,look) in Look.looks){
            val u=look.uniforms
            assertEquals(if(name=="原生")1f else 0f,u[22],0f)
            assertEquals(palettes.getValue(name),u[23],0f)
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
        assertEquals("西柚色",restored.second.label(Knob.ROSE))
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
        assertEquals(Finish.ADVANCED,Look().finish)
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
        val enabled=Controls(native,motion=true,comparison=Comparison.AXIS)
        assertTrue(enabled.compare)
        assertFalse(enabled.interpolate)
        assertTrue(enabled.copy(comparison=Comparison.OFF).interpolate)
        assertFalse(enabled.copy(on=false).compare)
        assertFalse(enabled.copy(original=true).compare)
    }
}
