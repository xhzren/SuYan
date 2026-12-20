package cn.lumina.player

import kotlin.math.roundToInt

// Names are preference keys. Numeric IDs are stable across GLES and desktop replay.
sealed interface MakeupStyle {
    val name:String
    val code:Int
    val title:String
    val initial:Int
    val slot:MakeupSlot get()=when(this){
        is EyeStyle -> MakeupSlot.EYE
        is LipStyle -> MakeupSlot.LIP
        is BlushStyle -> MakeupSlot.BLUSH
        is ContourStyle -> MakeupSlot.CONTOUR
    }
}

enum class EyeStyle(override val code:Int,override val title:String,override val initial:Int,
                    val followsLids:Boolean=false):MakeupStyle {
    NONE(0,"无",0), CLASSIC(1,"经典",45), ICE(2,"冰透",30,true),
    MOCHA(3,"美拉德",100,true), MANHWA(4,"韩漫",60,true)
}

enum class LipStyle(override val code:Int,override val title:String,override val initial:Int=100):MakeupStyle {
    NONE(0,"无",0), CORAL(1,"珊瑚色"), GRAPEFRUIT(2,"西柚色"), ROSE(3,"豆沙粉"),
    ORANGE(4,"元气橘"), VINTAGE(5,"复古红")
}

enum class BlushStyle(override val code:Int,override val title:String,override val initial:Int=100):MakeupStyle {
    NONE(0,"无",0), DAILY(1,"日常"), TANGERINE(2,"甜橙"), ROSE(3,"蔷薇"),
    CHIC(4,"知性"), FROST(5,"冻伤")
}

enum class ContourStyle(override val code:Int,override val title:String,override val initial:Int=40):MakeupStyle {
    NONE(0,"无",0), NATURAL(1,"自然",0), SCULPT(2,"英俊"), GLOW(3,"水光"),
    VFACE(4,"V脸"), YOUTH(5,"减龄")
}

enum class MakeupSlot(val knob:Knob,val title:String,val prefix:String,val options:List<MakeupStyle>) {
    EYE(Knob.SHADOW,"眼妆","eye",EyeStyle.entries),
    LIP(Knob.ROSE,"口红","lip",LipStyle.entries),
    BLUSH(Knob.ROUGE,"腮红","blush",BlushStyle.entries),
    CONTOUR(Knob.CONTOUR,"立体","contour",ContourStyle.entries);

    val preference get()=prefix+"Style"
    companion object {
        fun forKnob(key:Knob?)=entries.find{it.knob==key}
    }
}

data class Makeup(
    val eye:EyeStyle=EyeStyle.NONE,
    val lip:LipStyle=LipStyle.NONE,
    val blush:BlushStyle=BlushStyle.NONE,
    val contour:ContourStyle=ContourStyle.NONE
) {
    operator fun get(slot:MakeupSlot):MakeupStyle=when(slot){
        MakeupSlot.EYE -> eye
        MakeupSlot.LIP -> lip
        MakeupSlot.BLUSH -> blush
        MakeupSlot.CONTOUR -> contour
    }
    fun with(style:MakeupStyle)=when(style){
        is EyeStyle -> copy(eye=style)
        is LipStyle -> copy(lip=style)
        is BlushStyle -> copy(blush=style)
        is ContourStyle -> copy(contour=style)
    }

    // Prior to v6, lip, blush and contour were implied by the base palette.
    // Preserve a positive manual slider even on recipes that shipped without it.
    fun restore(values:List<Float>,saved:Map<String,*>):Makeup {
        var result=this
        for(slot in MakeupSlot.entries){
            val name=saved[slot.preference]
            val selected=slot.options.find{it.name==name}
            if(selected!=null)result=result.with(selected)
            else if(this[slot].code==0 && values[slot.knob.ordinal]>0f){
                result=result.with(when(slot){
                    MakeupSlot.EYE -> EyeStyle.CLASSIC
                    MakeupSlot.LIP -> LipStyle.ROSE
                    MakeupSlot.BLUSH -> BlushStyle.DAILY
                    MakeupSlot.CONTOUR -> ContourStyle.NATURAL
                })
            }
        }
        return result
    }
}

// Unscaled strengths, including a deliberate zero. Reuse the v5 eyeLevel_* keys.
class MakeupLevels(saved:Map<String,*>) {
    private fun key(style:MakeupStyle)=style.slot.prefix+"Level_"+style.name
    private val levels=MakeupSlot.entries.flatMap{it.options}.filter{it.code!=0}.associateWith {
        (saved[key(it)] as? Int)?.coerceIn(0,100) ?: it.initial
    }.toMutableMap()
    fun record(look:Look,slot:MakeupSlot){
        val style=look.makeup[slot]
        if(style.code!=0)levels[style]=(look.strength(slot.knob)*100).roundToInt()
    }
    fun select(look:Look,style:MakeupStyle):Look {
        if(style==look.makeup[style.slot])return look
        record(look,style.slot)
        return look.withStyle(style,levels[style] ?: style.initial)
    }
    fun save(put:(String,Int)->Unit){
        for((style,value) in levels)put(key(style),value)
    }
}
