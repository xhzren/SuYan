package cn.lumina.player

// The first eight positions are also the keys in 0.3.x preferences. Append only.
// After those eight, each row is one vec4 in FINAL_FRAG.uAdjust.
enum class Knob(val label:String, val min:Int=0, val max:Int=100) {
    SMOOTH("磨皮"), LIGHT("美白"), RED("红润"), SLIM("瘦脸"),
    EYES("大眼"), NOSE("瘦鼻"), DETAIL("清晰"), LIPS("唇色"),
    SMALL("小脸"), NARROW("窄脸"), CHEEKBONE("瘦颧骨"), JAW("下颌"),
    HEAD("小头"), FOREHEAD("额头",-50,50), FOLD("法令纹"), IRIS("瞳孔大小",-50,50),
    LID("眼睑下至",-50,50), CIRCLES("黑眼圈"), WING("鼻翼",-50,50), BRIDGE("鼻梁",-50,50),
    SMILE("微笑"), SHAPE("嘴形",-50,50), POSITION("嘴巴位置",-50,50), WIDTH("嘴巴宽度",-50,50),
    UPPER("丰上唇",-50,50), TEETH("白牙"), ROSE("豆沙粉"), ROUGE("腮红"),
    SHADOW("眼妆"), CONTOUR("立体");

    fun clamp(v:Float)=if(v.isFinite())v.coerceIn(min/100f,max/100f) else 0f
    companion object {
        val sections=linkedMapOf(
            "肤质" to listOf(SMOOTH,LIGHT,DETAIL,RED,FOLD,CIRCLES,TEETH),
            "脸型" to listOf(SLIM,SMALL,NARROW,CHEEKBONE,JAW,HEAD,FOREHEAD),
            "眼鼻" to listOf(EYES,IRIS,LID,NOSE,WING,BRIDGE,SHADOW,CONTOUR),
            "唇颊" to listOf(SMILE,SHAPE,POSITION,WIDTH,UPPER,LIPS,ROSE,ROUGE))
    }
}

// The base palette controls skin and geometry. A recipe also supplies its starting makeup.
enum class Finish(val palette:Float=0f,val makeup:Makeup=Makeup()) {
    STANDARD, NATIVE,
    FROZEN(1f,Makeup(EyeStyle.CLASSIC,LipStyle.GRAPEFRUIT,BlushStyle.DAILY,ContourStyle.YOUTH)),
    YOUTH(2f,Makeup(EyeStyle.MANHWA,LipStyle.GRAPEFRUIT,BlushStyle.FROST,ContourStyle.YOUTH)),
    INNOCENT(3f,Makeup(lip=LipStyle.CORAL,contour=ContourStyle.NATURAL)),
    CLASSIC(4f,Makeup(EyeStyle.MANHWA,LipStyle.CORAL,BlushStyle.DAILY,ContourStyle.NATURAL)),
    ADVANCED(5f,Makeup(EyeStyle.MOCHA,LipStyle.VINTAGE,BlushStyle.CHIC,ContourStyle.VFACE));

    fun label(key:Knob?):String = when(key){
        null -> "总强度"
        Knob.SLIM -> when(this){
            FROZEN,YOUTH,CLASSIC,ADVANCED -> "自然瘦脸"
            else -> key.label
        }
        else -> key.label
    }
}

data class Look(
    val smooth:Float, val light:Float, val blush:Float, val slim:Float,
    val eyes:Float, val nose:Float, val detail:Float, val lips:Float,
    private val extra:List<Float> = List(Knob.entries.size-8){0f},
    val finish:Finish=Finish.STANDARD,
    val makeup:Makeup=finish.makeup
) {
    private constructor(a:List<Float>,finish:Finish,makeup:Makeup=finish.makeup):
        this(a[0],a[1],a[2],a[3],a[4],a[5],a[6],a[7],a.drop(8),finish,makeup)

    // Both first launch and the reset button use the recorded 高级 recipe.
    constructor():this(recipe(
        Knob.SMOOTH to 60, Knob.LIGHT to 20, Knob.SLIM to 40,
        Knob.NARROW to 20, Knob.CHEEKBONE to 20, Knob.HEAD to 30,
        Knob.FOLD to 30, Knob.CIRCLES to 50, Knob.NOSE to 30,
        Knob.WING to 15, Knob.BRIDGE to 10, Knob.POSITION to 10,
        Knob.TEETH to 20, Knob.ROSE to 20, Knob.ROUGE to 70,
        Knob.SHADOW to 45, Knob.CONTOUR to 40),Finish.ADVANCED)

    fun values() = floatArrayOf(smooth,light,blush,slim,eyes,nose,detail,lips)+extra
    // uAdjust[5] holds eye makeup, contour, native tone and the unscaled palette ID.
    val uniforms=FloatArray(24){extra.getOrElse(it){0f}}.also{
        it[22]=if(finish==Finish.NATIVE)1f else 0f
        it[23]=finish.palette
    }
    internal val extended=extra.any{it!=0f}
    internal val whiteningOnly get()=light>0f && !extended && smooth==0f && blush==0f &&
        slim==0f && eyes==0f && nose==0f && detail==0f && lips==0f
    val eye get()=makeup.eye
    val shadow get()=strength(Knob.SHADOW)
    fun strength(key:Knob)=if(key.ordinal>=8)extra[key.ordinal-8] else values()[key.ordinal]
    fun label(key:Knob?):String {
        val slot=MakeupSlot.forKnob(key) ?: return finish.label(key)
        val style=makeup[slot]
        return when {
            style.code==0 -> slot.title
            slot==MakeupSlot.LIP -> style.title
            else -> style.title+slot.title
        }
    }
    fun withStyle(style:MakeupStyle,percent:Int)=from(values().apply{
        this[style.slot.knob.ordinal]=percent/100f
    },finish,makeup.with(style))
    fun edit(index:Int,v:Float)=from(values().apply{this[index]=v},finish,makeup)
    fun scaled(percent:Int):Look {
        if(percent==100)return this
        val factor=percent.coerceIn(0,100)/100f
        return from(values().apply{for(i in indices)this[i]*=factor},finish,makeup)
    }
    companion object {
        const val defaultName="高级"
        // Omitted controls are off, including menu entries marked 无.
        private fun recipe(vararg settings:Pair<Knob,Int>):List<Float> {
            val values=MutableList(Knob.entries.size){0f}
            for((key,percent) in settings)values[key.ordinal]=key.clamp(percent/100f)
            return values
        }
        private fun innocentStyle()=Look(recipe(
            Knob.SMOOTH to 30, Knob.LIGHT to 70, Knob.HEAD to 20,
            Knob.FOLD to 30, Knob.EYES to 40, Knob.IRIS to 5,
            Knob.LID to 10, Knob.CIRCLES to 50, Knob.NOSE to 30,
            Knob.WING to 10, Knob.TEETH to 20, Knob.ROSE to 15,
            Knob.CONTOUR to 30),Finish.INNOCENT)

        private fun classicStyle()=Look(recipe(
            Knob.SMOOTH to 60, Knob.LIGHT to 40, Knob.SLIM to 35,
            Knob.CHEEKBONE to 20, Knob.JAW to 10, Knob.HEAD to 50,
            Knob.FOLD to 30, Knob.EYES to 30, Knob.IRIS to 5,
            Knob.LID to 10, Knob.CIRCLES to 50, Knob.NOSE to 30,
            Knob.WING to 10, Knob.BRIDGE to 10, Knob.SMILE to 5,
            Knob.POSITION to 10, Knob.WIDTH to -5, Knob.UPPER to 5,
            Knob.TEETH to 20, Knob.ROSE to 40, Knob.ROUGE to 20,
            Knob.SHADOW to 20, Knob.CONTOUR to 40),Finish.CLASSIC)

        private fun nativeStyle():Look {
            val v=FloatArray(Knob.entries.size)
            fun set(key:Knob,percent:Int){v[key.ordinal]=percent/100f}
            set(Knob.SMOOTH,30);set(Knob.LIGHT,50)
            set(Knob.CHEEKBONE,20);set(Knob.JAW,20);set(Knob.HEAD,40)
            set(Knob.FOREHEAD,-25);set(Knob.FOLD,30)
            set(Knob.EYES,20);set(Knob.LID,10);set(Knob.CIRCLES,35)
            set(Knob.NOSE,15);set(Knob.WING,10);set(Knob.BRIDGE,10)
            set(Knob.SMILE,5);set(Knob.POSITION,10);set(Knob.WIDTH,-5)
            set(Knob.UPPER,10);set(Knob.TEETH,20)
            return from(v,Finish.NATIVE)
        }
        private fun frozenStyle():Look {
            val v=FloatArray(Knob.entries.size)
            fun set(key:Knob,percent:Int){v[key.ordinal]=percent/100f}
            set(Knob.SMOOTH,90);set(Knob.LIGHT,60);set(Knob.SLIM,40)
            set(Knob.CHEEKBONE,20);set(Knob.JAW,20);set(Knob.HEAD,35)
            set(Knob.FOLD,40);set(Knob.EYES,50);set(Knob.IRIS,5)
            set(Knob.LID,10);set(Knob.CIRCLES,90);set(Knob.NOSE,45)
            set(Knob.WING,20);set(Knob.BRIDGE,10);set(Knob.SMILE,10)
            set(Knob.SHAPE,5);set(Knob.POSITION,15);set(Knob.WIDTH,-20)
            set(Knob.UPPER,20);set(Knob.TEETH,20);set(Knob.ROSE,50)
            set(Knob.ROUGE,40);set(Knob.SHADOW,45);set(Knob.CONTOUR,60)
            return from(v,Finish.FROZEN)
        }
        private fun youthStyle():Look {
            val v=FloatArray(Knob.entries.size)
            fun set(key:Knob,percent:Int){v[key.ordinal]=percent/100f}
            set(Knob.SMOOTH,60);set(Knob.LIGHT,60);set(Knob.SLIM,60)
            set(Knob.SMALL,30);set(Knob.CHEEKBONE,10);set(Knob.JAW,10)
            set(Knob.HEAD,60);set(Knob.FOLD,30);set(Knob.EYES,45)
            set(Knob.IRIS,5);set(Knob.LID,15);set(Knob.CIRCLES,50)
            set(Knob.NOSE,15);set(Knob.WING,10);set(Knob.BRIDGE,10)
            set(Knob.SMILE,20);set(Knob.POSITION,20);set(Knob.WIDTH,-10)
            set(Knob.UPPER,10);set(Knob.TEETH,20);set(Knob.ROSE,50)
            set(Knob.ROUGE,70);set(Knob.SHADOW,60);set(Knob.CONTOUR,40)
            return from(v,Finish.YOUTH)
        }
        val looks=linkedMapOf(defaultName to Look(), "童真" to innocentStyle(), "经典" to classicStyle(),
            "原生" to nativeStyle(),
            "冻龄" to frozenStyle(), "幼态" to youthStyle(),
            "精致" to Look(.64f,.32f,.27f,0f,.34f,.32f,.21f,.30f))
        fun from(v:FloatArray,finish:Finish=Finish.STANDARD,makeup:Makeup?=null):Look {
            val a=Knob.entries.map{it.clamp(v.getOrElse(it.ordinal){0f})}.toMutableList()
            val selected=makeup ?: finish.makeup.restore(a,emptyMap<String,Any>())
            for(slot in MakeupSlot.entries)if(selected[slot].code==0)a[slot.knob.ordinal]=0f
            return Look(a,finish,selected)
        }
        fun restore(saved:Map<String,*>):Pair<String,Look> {
            val name=saved["preset"] as? String
            if(name!=null)looks[name]?.let{return name to it}
            // A versioned preset saved all eight original sliders. Keep that
            // snapshot as custom when its button is retired.
            val retired=name in listOf("自然","清透","暖颜") && "lookVersion" in saved &&
                (0..7).all{saved["v"+it] is Float}
            if(name!="自定" && !retired)return defaultName to looks.getValue(defaultName)
            // Preserve pre-0.4.3 fallback values for partial custom snapshots.
            // In particular, never inherit new makeup from the default preset.
            val values=Look(.94f,.13f,.10f,.79f,.71f,.73f,.46f,.20f).values()
            for(i in values.indices)values[i]=saved["v"+i] as? Float ?: values[i]
            val finish=if(retired)Finish.STANDARD else
                Finish.entries.find{it.name==saved["finish"]} ?:
                if(saved["nativeCurve"]==true)Finish.NATIVE else Finish.STANDARD
            val makeup=finish.makeup.restore(values.asList(),if(retired)emptyMap<String,Any>() else saved)
            return "自定" to from(values,finish,makeup)
        }
    }
}

enum class Comparison(val title:String) {
    OFF("关闭"), DUAL("双屏"), AXIS("水平轴");
    fun next()=when(this){ OFF->DUAL; DUAL->AXIS; AXIS->OFF }
    fun hint(wide:Boolean)=when(this){
        OFF->"已关闭对比"
        DUAL->if(wide)"双屏 · 上原片，下美颜，拖动画面调整位置" else "双屏 · 左原片，右美颜"
        AXIS->"水平轴 · 左原片，右美颜，拖动白线调整"
    }
}

data class Controls(val look:Look,val on:Boolean=true,val comparison:Comparison=Comparison.OFF,
                    val original:Boolean=false,val motion:Boolean=false,val amount:Int=100) {
    val effective=look.scaled(amount)
    val mode get()=if(on && !original)comparison else Comparison.OFF
    val compare get()=mode!=Comparison.OFF
    fun nextComparison()=copy(on=true,comparison=mode.next(),original=false)
    fun toggleBeauty()=copy(on=!on,comparison=Comparison.OFF,original=false)
    val interpolate get()=motion && !compare && !original
}
