package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class MakeupTest {
    private val slots=MakeupSlot.entries
    private val empty=emptyMap<String,Any>()

    @Test fun labelsOrderAndStartingLevelsMatchRecordings(){
        val names=mapOf(
            MakeupSlot.LIP to "无 珊瑚色 西柚色 豆沙粉 元气橘 复古红",
            MakeupSlot.BLUSH to "无 日常 甜橙 蔷薇 知性 冻伤",
            MakeupSlot.CONTOUR to "无 自然 英俊 水光 V脸 减龄")
        for((slot,labels) in names){
            assertEquals(labels,slot.options.joinToString(" "){it.title})
            assertEquals((0..5).toList(),slot.options.map{it.code})
            val expected=if(slot==MakeupSlot.CONTOUR)listOf(0,0,40,40,40,40)
                else listOf(0,100,100,100,100,100)
            assertEquals(expected,slot.options.map{it.initial})
            for(style in slot.options)assertEquals(slot,style.slot)
        }
    }

    @Test fun eachSelectionChangesOnlyOneModuleOnAllPresets(){
        for(base in Look.looks.values)for(slot in slots)for(style in slot.options){
            val changed=base.withStyle(style,67)
            val expected=base.values()
            expected[slot.knob.ordinal]=if(style.code==0)0f else .67f
            assertArrayEquals(expected,changed.values(),0f)
            assertEquals(base.finish,changed.finish)
            for(other in slots)assertEquals(if(other==slot)style else base.makeup[other],changed.makeup[other])
            assertEquals(changed.makeup,changed.scaled(0).makeup)
            assertEquals(changed.makeup,changed.edit(Knob.WIDTH.ordinal,-.32f).makeup)
            assertEquals(changed.strength(slot.knob)/2,changed.scaled(50).strength(slot.knob),.00001f)
        }
    }

    @Test fun independentMemoryIncludesZeroDuplicateNamesAndV5Eyes(){
        val levels=MakeupLevels(mapOf("eyeLevel_ICE" to 73))
        var look=levels.select(Look(),EyeStyle.ICE)
        assertEquals(.73f,look.shadow,0f)
        val edits=mapOf(LipStyle.ROSE to 0,BlushStyle.ROSE to 31,ContourStyle.GLOW to 89)
        for((style,level) in edits){
            look=levels.select(look,style).edit(style.slot.knob.ordinal,level/100f)
            levels.record(look,style.slot)
            look=levels.select(look,style.slot.options.first())
        }
        val saved=mutableMapOf<String,Int>()
        levels.save{key,value->saved[key]=value}
        val restored=MakeupLevels(saved)
        for((style,level) in edits)look=restored.select(look,style).also{
            assertEquals(level/100f,it.strength(style.slot.knob),0f)
            assertEquals(style,it.makeup[style.slot])
        }
        assertEquals(.73f,look.shadow,0f)
        assertEquals(.4f,MakeupLevels(empty).select(Look(),ContourStyle.SCULPT).strength(Knob.CONTOUR),0f)
    }

    @Test fun migrationAndExplicitNoneSurviveReload(){
        for(base in Look.looks.values){
            val prefs=mutableMapOf<String,Any>("preset" to "自定","finish" to base.finish.name,
                "lookVersion" to 5,"eyeStyle" to base.eye.name)
            base.values().forEachIndexed{i,v->prefs["v"+i]=v}
            assertEquals(base,Look.restore(prefs).second)
        }
        val mixed=Look().withStyle(LipStyle.ORANGE,64).withStyle(BlushStyle.NONE,99)
            .withStyle(ContourStyle.SCULPT,0).withStyle(EyeStyle.ICE,73)
        val prefs=mutableMapOf<String,Any>("preset" to "自定","finish" to mixed.finish.name,"lookVersion" to 6)
        mixed.values().forEachIndexed{i,v->prefs["v"+i]=v}
        for(slot in slots)prefs[slot.preference]=mixed.makeup[slot].name
        prefs["v"+Knob.ROUGE.ordinal]=.72f
        assertEquals(mixed,Look.restore(prefs).second)
        prefs["preset"]="高级"
        assertEquals(Look(),Look.restore(prefs).second)
    }

    @Test fun oldManualValuesAndOutOfRangePreferences(){
        val old=mapOf("preset" to "自定","finish" to "STANDARD","v26" to .67f,
            "v27" to .43f,"v29" to .88f,"lipStyle" to "UNKNOWN")
        val look=Look.restore(old).second
        assertEquals(Makeup(lip=LipStyle.ROSE,blush=BlushStyle.DAILY,contour=ContourStyle.NATURAL),look.makeup)
        assertEquals(.43f,look.strength(Knob.ROUGE),0f)
        val levels=MakeupLevels(mapOf("lipLevel_ORANGE" to -9,"contourLevel_GLOW" to 190))
        assertEquals(0f,levels.select(look,LipStyle.ORANGE).strength(Knob.ROSE),0f)
        assertEquals(1f,levels.select(look,ContourStyle.GLOW).strength(Knob.CONTOUR),0f)
    }

    @Test fun changingOnlyTheStyleInvalidatesPausedRendering(){
        for(slot in slots){
            val a=Look().withStyle(slot.options[1],41)
            val b=a.withStyle(slot.options[2],41)
            assertArrayEquals(a.values(),b.values(),0f)
            assertNotEquals(Controls(a).effective,Controls(b).effective)
        }
    }
}
