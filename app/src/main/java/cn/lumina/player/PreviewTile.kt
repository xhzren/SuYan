package cn.lumina.player

import android.content.Context
import android.graphics.*
import android.view.View
import android.widget.Button
import kotlin.math.min

// Scalable local illustrations. No frame capture or network artwork.
class PreviewTile(ctx:Context,private val title:String,private val eye:EyeStyle?):View(ctx) {
    private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap=Paint.Cap.ROUND
        strokeJoin=Paint.Join.ROUND
        textAlign=Paint.Align.CENTER
    }
    private val box=RectF(0f,0f,100f,100f)
    private val clip=Path().apply{addRoundRect(box,23f,23f,Path.Direction.CW)}
    private val frame=RectF(-7f,-7f,107f,107f)
    init {
        contentDescription=if(eye==null)"$title 风格" else if(eye==EyeStyle.NONE)"无眼妆" else title+"眼妆"
        isFocusable=true
    }
    override fun getAccessibilityClassName():CharSequence=Button::class.java.name
    override fun drawableStateChanged(){super.drawableStateChanged();invalidate()}
    private fun fill(color:Int){
        p.style=Paint.Style.FILL;p.color=color;p.shader=null
    }
    private fun line(color:Int,size:Float){
        fill(color);p.style=Paint.Style.STROKE;p.strokeWidth=size
    }
    private fun gradient(a:Int,b:Int){
        fill(Color.WHITE)
        p.shader=LinearGradient(8f,0f,87f,100f,a,b,Shader.TileMode.CLAMP)
    }
    override fun onDraw(c:Canvas){
        val unit=min(context.dp(52).toFloat(),width-context.dp(10).toFloat())/100f
        val x=width*.5f
        c.save()
        c.translate(x,context.dp(33).toFloat())
        c.scale(unit,unit)
        if(isPressed)c.scale(.94f,.94f)
        c.translate(-50f,-50f)
        if(isSelected || isFocused){
            line(if(isSelected)accent else paper,3.5f)
            c.drawRoundRect(frame,29f,29f,p)
        }
        c.clipPath(clip)
        if(eye==null)emblem(c) else drawEye(c,eye)
        c.restore()
        fill(if(isSelected)accent else paper)
        p.textSize=context.dp(12).toFloat()
        p.isFakeBoldText=isSelected
        c.drawText(title,x,context.dp(81).toFloat(),p)
    }

    private fun drawEye(c:Canvas,style:EyeStyle){
        if(style==EyeStyle.NONE){
            c.drawColor(tile)
            line(dim,4f)
            c.drawCircle(50f,50f,25f,p)
            c.drawLine(33f,33f,67f,67f,p)
            return
        }
        val ice=style==EyeStyle.ICE
        val mocha=style==EyeStyle.MOCHA
        val pink=style==EyeStyle.MANHWA
        val pigment=when(style){
            EyeStyle.ICE -> 0xffe5acbc.toInt()
            EyeStyle.MOCHA -> 0xff955440.toInt()
            EyeStyle.MANHWA -> 0xffeb8077.toInt()
            else -> 0xffc97b63.toInt()
        }
        gradient(if(ice)0xfffff6f7.toInt() else 0xffffe6d1.toInt(),if(mocha)0xffebaf98.toInt() else 0xffffdfd7.toInt())
        c.drawRect(box,p)
        c.save();c.scale(1f,.75f)
        p.shader=RadialGradient(54f,66f,54f,pigment,pigment and 0xffffff,Shader.TileMode.CLAMP)
        c.drawCircle(54f,66f,54f,p)
        c.restore()
        val lid=Path().apply{moveTo(10f,59f);cubicTo(27f,34f,49f,28f,87f,48f)}
        val white=Path(lid).apply{cubicTo(66f,77f,34f,68f,10f,59f);close()}
        line(pigment,2.8f)
        c.drawPath(Path().apply{moveTo(24f,66f);quadTo(54f,86f,84f,53f)},p)
        c.save();c.clipPath(white)
        gradient(0xffbd9c9c.toInt(),Color.WHITE);c.drawRect(box,p)
        fill(0xff38262f.toInt());c.drawCircle(48f,48f,18f,p)
        gradient(if(ice)0xff42304a.toInt() else 0xff342125.toInt(),if(ice)0xffafa6dc.toInt() else 0xffc27a48.toInt())
        c.drawCircle(48f,48f,15f,p)
        fill(0xff291d28.toInt());c.drawCircle(48f,48f,10f,p)
        fill(Color.WHITE);c.drawCircle(42f,45f,3.8f,p);c.drawCircle(54f,53f,1.9f,p)
        c.restore()
        line(0x7092564c,1.7f);c.save();c.translate(1f,-7f);c.drawPath(lid,p);c.restore()
        line(if(ice)0xff795566.toInt() else 0xff472930.toInt(),if(mocha)4.5f else 3.2f)
        c.drawPath(lid,p)
        if(pink || mocha){
            fill(0xff41222b.toInt())
            c.drawPath(Path().apply{
                moveTo(62f,37f);quadTo(82f,45f,97f,39f);quadTo(88f,51f,77f,52f);close()
            },p)
        }
        line(0xff553337.toInt(),if(mocha)2.7f else 1.6f)
        for(i in 0..5){
            val x=43f+7*i
            val y=36f+i*i*.39f
            c.drawPath(Path().apply{moveTo(x,y);quadTo(x+i+3,y-2,x+2*i,y-if(pink||ice)11 else 7)},p)
        }
        if(ice||pink){
            fill(Color.WHITE);c.drawCircle(33f,70f,2f,p);c.drawCircle(42f,72f,1.4f,p)
            if(ice){c.drawCircle(22f,66f,2.5f,p);c.drawCircle(57f,59f,2.5f,p)}
        }
    }

    private fun emblem(c:Canvas){
        val (start,end)=when(title){
            "高级" -> 0xfff4ccaa.toInt() to 0xff9d4e40.toInt()
            "童真" -> 0xffffc8df.toInt() to 0xffd65883.toInt()
            "经典" -> 0xffffc0ab.toInt() to 0xffb14056.toInt()
            "原生" -> 0xffbce7d4.toInt() to 0xff3e827a.toInt()
            "冻龄" -> 0xffc0eaff.toInt() to 0xff5774c9.toInt()
            "幼态" -> 0xfff6c0f5.toInt() to 0xffa16cc6.toInt()
            else -> 0xffd9c3ff.toInt() to 0xff6351a8.toInt()
        }
        gradient(start,end);c.drawRect(box,p)
        fill(0x23ffffff);c.drawCircle(92f,80f,48f,p);c.drawCircle(-4f,9f,44f,p)
        line(Color.WHITE,4f)
        when(title){
            "高级" -> {
                c.drawPath(Path().apply{
                    moveTo(26f,65f);lineTo(18f,34f);lineTo(39f,49f);lineTo(50f,24f)
                    lineTo(61f,49f);lineTo(82f,34f);lineTo(74f,65f);close()
                },p)
                c.drawLine(30f,75f,70f,75f,p)
            }
            "童真" -> {
                repeat(5){c.drawOval(38f,18f,62f,46f,p);c.rotate(72f,50f,50f)}
                fill(Color.WHITE);c.drawCircle(50f,50f,7f,p)
            }
            "经典" -> {
                c.drawPath(Path().apply{
                    moveTo(17f,52f);quadTo(40f,28f,50f,39f);quadTo(60f,28f,83f,52f)
                    quadTo(51f,90f,17f,52f);quadTo(50f,57f,83f,52f)
                },p)
            }
            "原生" -> c.drawPath(Path().apply{
                moveTo(30f,69f);quadTo(13f,32f,79f,22f);quadTo(76f,86f,30f,69f)
                moveTo(21f,80f);lineTo(58f,44f)
            },p)
            "冻龄" -> repeat(6){
                c.drawLine(50f,50f,50f,17f,p)
                c.drawLine(50f,34f,40f,24f,p);c.drawLine(50f,34f,60f,24f,p)
                c.rotate(60f,50f,50f)
            }
            "幼态" -> c.drawPath(Path().apply{
                moveTo(50f,76f);cubicTo(-16f,24f,37f,13f,50f,39f)
                cubicTo(63f,13f,116f,24f,50f,76f)
            },p)
            else -> c.drawPath(Path().apply{
                moveTo(16f,42f);lineTo(33f,24f);lineTo(67f,24f);lineTo(84f,42f)
                lineTo(50f,78f);close();lineTo(84f,42f);moveTo(33f,24f)
                lineTo(50f,78f);lineTo(67f,24f)
            },p)
        }
    }
}
