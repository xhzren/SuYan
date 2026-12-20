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

// The makeup and tone response stay with a look when it becomes custom.
enum class Finish(val palette:Float=0f) {
    STANDARD, NATIVE, FROZEN(1f), YOUTH(2f);

    fun label(key:Knob?):String {
        if(key==null)return "总强度"
        if(this!=FROZEN && this!=YOUTH)return key.label
        return when(key){
            Knob.SLIM -> "自然瘦脸"
            Knob.ROSE -> "西柚色"
            Knob.ROUGE -> if(this==FROZEN)"日常腮红" else key.label
            Knob.SHADOW -> if(this==YOUTH)"韩漫眼妆" else "经典眼妆"
            Knob.CONTOUR -> "减龄立体"
            else -> key.label
        }
    }
}

data class Look(
    val smooth:Float=.94f, val light:Float=.13f, val blush:Float=.10f,
    val slim:Float=.79f, val eyes:Float=.71f, val nose:Float=.73f,
    val detail:Float=.46f, val lips:Float=.20f,
    private val extra:List<Float> = List(Knob.entries.size-8){0f},
    val finish:Finish=Finish.STANDARD
) {
    fun values() = floatArrayOf(smooth,light,blush,slim,eyes,nose,detail,lips)+extra
    // uAdjust[5] holds eye makeup, contour, native tone and the unscaled palette ID.
    val uniforms=FloatArray(24){extra.getOrElse(it){0f}}.also{
        it[22]=if(finish==Finish.NATIVE)1f else 0f
        it[23]=finish.palette
    }
    internal val extended=extra.any{it!=0f}
    fun edit(index:Int,v:Float)=from(values().apply{this[index]=v},finish)
    fun scaled(percent:Int):Look {
        if(percent==100)return this
        val factor=percent.coerceIn(0,100)/100f
        return from(values().apply{for(i in indices)this[i]*=factor},finish)
    }
    companion object {
        const val defaultName="高级"
        private fun nativeStyle():Look {
            val v=FloatArray(Knob.entries.size)
            fun set(key:Knob,percent:Int){v[key.ordinal]=percent/100f}
            set(Knob.SMOOTH,30);set(Knob.LIGHT,50)
            set(Knob.CHEEKBONE,20);set(Knob.JAW,20);set(Knob.HEAD,40)
            set(Knob.FOREHEAD,-25);set(Knob.FOLD,30)
            set(Knob.EYES,20);set(Knob.LID,10);set(Knob.CIRCLES,35)
            set(Knob.NOSE,15);set(Knob.WING,10);set(Knob.BRIDGE,10)
            set(Knob.SMILE,5);set(Knob.POSITION,10);set(Knob.WIDTH,-5)
            set(Knob.UPPER,10);set(Knob.TEETH,20);set(Knob.ROSE,50)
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
            set(Knob.SHADOW,60);set(Knob.CONTOUR,40)
            return from(v,Finish.YOUTH)
        }
        val looks=linkedMapOf(defaultName to Look(), "原生" to nativeStyle(),
            "冻龄" to frozenStyle(), "幼态" to youthStyle(),
            "精致" to Look(.64f,.32f,.27f,.48f,.34f,.32f,.21f,.30f))
        fun from(v:FloatArray,finish:Finish=Finish.STANDARD):Look {
            val a=Knob.entries.map{it.clamp(v.getOrElse(it.ordinal){0f})}
            return Look(a[0],a[1],a[2],a[3],a[4],a[5],a[6],a[7],a.drop(8),finish)
        }
        fun restore(saved:Map<String,*>):Pair<String,Look> {
            val name=saved["preset"] as? String
            if(name!=null)looks[name]?.let{return name to it}
            // A versioned preset saved all eight original sliders. Keep that
            // snapshot as custom when its button is retired.
            val retired=name in listOf("自然","清透","暖颜") && "lookVersion" in saved &&
                (0..7).all{saved["v"+it] is Float}
            if(name!="自定" && !retired)return defaultName to looks.getValue(defaultName)
            val values=Look().values()
            for(i in values.indices)values[i]=saved["v"+i] as? Float ?: values[i]
            val finish=if(retired)Finish.STANDARD else
                Finish.entries.find{it.name==saved["finish"]} ?:
                if(saved["nativeCurve"]==true)Finish.NATIVE else Finish.STANDARD
            return "自定" to from(values,finish)
        }
    }
}

data class Controls(val look:Look,val on:Boolean=true,val split:Boolean=false,
                    val original:Boolean=false,val motion:Boolean=false,val amount:Int=100) {
    val effective=look.scaled(amount)
    val compare get()=on && split && !original
    val interpolate get()=motion && !compare && !original
}
