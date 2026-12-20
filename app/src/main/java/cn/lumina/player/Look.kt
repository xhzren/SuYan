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

data class Look(
    val smooth:Float=.94f, val light:Float=.13f, val blush:Float=.10f,
    val slim:Float=.79f, val eyes:Float=.71f, val nose:Float=.73f,
    val detail:Float=.46f, val lips:Float=.20f,
    private val extra:List<Float> = List(Knob.entries.size-8){0f},
    val nativeCurve:Boolean=false
) {
    fun values() = floatArrayOf(smooth,light,blush,slim,eyes,nose,detail,lips)+extra
    // Six aligned vec4s. The final vec4 holds eye make-up, contour, tone curve and padding.
    val uniforms=FloatArray(24){extra.getOrElse(it){0f}}.also{it[22]=if(nativeCurve)1f else 0f}
    internal val extended=extra.any{it!=0f}
    fun edit(index:Int,v:Float)=from(values().apply{this[index]=v},nativeCurve)
    fun scaled(percent:Int):Look {
        if(percent==100)return this
        val factor=percent.coerceIn(0,100)/100f
        return from(values().apply{for(i in indices)this[i]*=factor},nativeCurve)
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
            return from(v,nativeCurve=true)
        }
        val looks=linkedMapOf(defaultName to Look(), "原生" to nativeStyle(),
            "自然" to Look(.54f,.19f,.13f,.24f,.20f,.14f,.22f,.12f),
            "清透" to Look(.40f,.42f,.12f,.16f,.15f,.10f,.22f,.17f),
            "暖颜" to Look(.54f,.22f,.52f,.19f,.16f,.13f,.10f,.36f),
            "精致" to Look(.64f,.32f,.27f,.48f,.34f,.32f,.21f,.30f))
        fun from(v:FloatArray,nativeCurve:Boolean=false):Look {
            val a=Knob.entries.map{it.clamp(v.getOrElse(it.ordinal){0f})}
            return Look(a[0],a[1],a[2],a[3],a[4],a[5],a[6],a[7],a.drop(8),nativeCurve)
        }
    }
}

data class Controls(val look:Look,val on:Boolean=true,val split:Boolean=false,
                    val original:Boolean=false,val motion:Boolean=false,val amount:Int=100) {
    val effective=look.scaled(amount)
    val compare get()=on && split && !original
    val interpolate get()=motion && !compare && !original
}
