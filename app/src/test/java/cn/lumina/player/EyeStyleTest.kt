package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class EyeStyleTest {
    private val empty=emptyMap<String,Any>()

    @Test fun presetPairsAreUnchanged(){
        val defaults=listOf(EyeStyle.MOCHA,EyeStyle.NONE,EyeStyle.MANHWA,EyeStyle.NONE,
            EyeStyle.CLASSIC,EyeStyle.MANHWA,EyeStyle.NONE)
        assertEquals(defaults,Look.looks.values.map{it.eye})
        assertEquals(listOf(0,1,2,3,4),EyeStyle.entries.map{it.code})
        assertEquals(listOf(0,45,30,100,60),EyeStyle.entries.map{it.initial})
    }

    @Test fun everyPresetCanWearEveryEyeWithoutAffectingTheRest(){
        for(base in Look.looks.values)for(style in EyeStyle.entries){
            val look=base.withStyle(style,82)
            val expected=base.values().apply{this[Knob.SHADOW.ordinal]=if(style==EyeStyle.NONE)0f else .82f}
            assertArrayEquals(expected,look.values(),0f)
            assertEquals(base.finish,look.finish)
            assertEquals(style,look.eye)
            assertEquals(style,look.scaled(0).eye)
            assertEquals(look.shadow*.5f,look.scaled(50).uniforms[20],.00001f)
            assertEquals(style,look.edit(Knob.SMOOTH.ordinal,.25f).eye)
        }
    }

    @Test fun zeroIsNotNoneAndHasItsOwnMemory(){
        val levels=MakeupLevels(empty)
        val start=Look.looks.getValue("童真")
        val ice=levels.select(start,EyeStyle.ICE)
        assertEquals(.30f,ice.shadow,0f)
        val zero=ice.edit(Knob.SHADOW.ordinal,0f)
        val other=levels.select(zero,EyeStyle.MANHWA).edit(Knob.SHADOW.ordinal,.73f)
        val off=levels.select(other,EyeStyle.NONE)
        assertEquals(start,off)
        val saved=mutableMapOf<String,Int>()
        levels.save{key,value->saved[key]=value}
        val restored=MakeupLevels(saved)
        assertEquals(zero,restored.select(off,EyeStyle.ICE))
        assertEquals(other,restored.select(zero,EyeStyle.MANHWA))
        assertEquals(0f,zero.shadow,0f)
        assertNotEquals(zero,off)
    }

    @Test fun customEyeRestoresAndOldSnapshotsUseTheirOwnRecipe(){
        val custom=Look().withStyle(EyeStyle.ICE,67)
        val saved=mutableMapOf<String,Any>("preset" to "自定","finish" to "ADVANCED","eyeStyle" to "ICE")
        custom.values().forEachIndexed{i,v->saved["v"+i]=v}
        assertEquals(custom,Look.restore(saved).second)
        saved["eyeStyle"]="NONE"
        assertEquals(0f,Look.restore(saved).second.shadow,0f)
        saved.remove("eyeStyle")
        saved["finish"]="FROZEN"
        assertEquals(EyeStyle.CLASSIC,Look.restore(saved).second.eye)
        saved["finish"]="YOUTH"
        assertEquals(EyeStyle.MANHWA,Look.restore(saved).second.eye)
        saved["finish"]="NATIVE"
        val legacy=Look.restore(saved).second
        assertEquals(EyeStyle.CLASSIC,legacy.eye)
        assertEquals(.67f,legacy.shadow,0f)
        saved["v"+Knob.SHADOW.ordinal]=0f
        assertEquals(EyeStyle.NONE,Look.restore(saved).second.eye)
        saved["preset"]="高级"
        assertEquals(Look(),Look.restore(saved).second)
    }

    @Test fun pausedChangeAtEqualStrengthInvalidatesTheLook(){
        val ice=Look().withStyle(EyeStyle.ICE,45)
        assertArrayEquals(Look().values(),ice.values(),0f)
        assertNotEquals(Look(),ice)
        assertNotEquals(Controls(Look()).effective,Controls(ice).effective)
    }
}
