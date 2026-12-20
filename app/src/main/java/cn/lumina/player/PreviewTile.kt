package cn.lumina.player

import android.content.Context
import android.graphics.*
import android.view.View
import android.widget.Button
import kotlin.math.min

// Scalable local illustrations. No frame capture or network artwork.
class PreviewTile(ctx:Context,private val title:String,private val style:MakeupStyle?):View(ctx) {
    private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap=Paint.Cap.ROUND
        strokeJoin=Paint.Join.ROUND
        textAlign=Paint.Align.CENTER
    }
    private val box=RectF(0f,0f,100f,100f)
    private val clip=Path().apply{addRoundRect(box,23f,23f,Path.Direction.CW)}
    private val frame=RectF(-7f,-7f,107f,107f)
    init {
        contentDescription=if(style==null)"$title 风格" else title+style.slot.title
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
        when {
            style==null -> emblem(c)
            style.code==0 -> drawNone(c)
            style is EyeStyle -> drawEye(c,style)
            style is LipStyle -> drawLip(c,style)
            else -> drawFace(c,style)
        }
        c.restore()
        fill(if(isSelected)accent else paper)
        p.textSize=context.dp(12).toFloat()
        p.isFakeBoldText=isSelected
        c.drawText(title,x,context.dp(81).toFloat(),p)
    }

    private fun drawNone(c:Canvas){
        c.drawColor(tile)
        line(dim,4f)
        c.drawCircle(50f,50f,25f,p)
        c.drawLine(33f,33f,67f,67f,p)
    }

    // Paint a soft elliptical patch in the tile's local coordinates.
    private fun wash(c:Canvas,x:Float,y:Float,w:Float,h:Float,color:Int,angle:Float=0f){
        c.save()
        c.translate(x,y)
        c.rotate(angle)
        c.scale(w,h)
        fill(color)
        p.shader=RadialGradient(0f,0f,1f,color,color and 0xffffff,Shader.TileMode.CLAMP)
        c.drawCircle(0f,0f,1f,p)
        c.restore()
    }

    private fun drawLip(c:Canvas,lip:LipStyle){
        val pigment=when(lip){
            LipStyle.CORAL -> 0xffe73446
            LipStyle.GRAPEFRUIT -> 0xfffa675f
            LipStyle.ROSE -> 0xffbd667a
            LipStyle.ORANGE -> 0xfff27635
            LipStyle.VINTAGE -> 0xffa61130
            LipStyle.NONE -> return
        }.toInt()
        gradient(0xfffff7ef.toInt(),0xffffe8f0.toInt())
        c.drawRect(box,p)
        wash(c,50f,57f,47f,27f,0x45a95067)
        val upper=Path().apply{
            moveTo(7f,46f)
            cubicTo(28f,46f,32f,25f,50f,36f)
            cubicTo(68f,25f,72f,46f,93f,46f)
        }
        val lips=Path(upper).apply{cubicTo(68f,83f,32f,83f,7f,46f);close()}
        fill(pigment)
        c.drawPath(lips,p)
        c.save()
        c.clipPath(lips)
        wash(c,50f,45f,50f,14f,0x963f071b.toInt())
        wash(c,49f,63f,34f,13f,0x88fff2cd.toInt())
        c.restore()
        line(0x80420b20.toInt(),1.6f)
        c.drawPath(Path().apply{moveTo(10f,46f);quadTo(50f,53f,90f,46f)},p)
        line(0xc4ffffff.toInt(),2.2f)
        c.drawLine(54f,63f,62f,61f,p)
        c.drawPoint(68f,58f,p)
    }

    private fun drawFace(c:Canvas,style:MakeupStyle){
        gradient(0xff845358.toInt(),0xff3b273c.toInt())
        c.drawRect(box,p)
        val oval=Path().apply{
            moveTo(10f,15f);cubicTo(10f,-19f,90f,-19f,90f,15f)
            cubicTo(97f,67f,67f,97f,50f,97f)
            cubicTo(33f,97f,3f,67f,10f,15f)
        }
        gradient(0xffffe9d8.toInt(),0xfff9c7b7.toInt())
        c.drawPath(oval,p)
        c.clipPath(oval)
        val dark=0xc890463b.toInt()
        val light=0xf5fffafa.toInt()
        repeat(2){
            c.save()
            if(it==1)c.scale(-1f,1f,50f,50f)
            when(style){
                BlushStyle.DAILY -> wash(c,26f,58f,21f,15f,0xefef5f84.toInt())
                BlushStyle.TANGERINE -> wash(c,24f,55f,25f,11f,0xffff8129.toInt(),10f)
                BlushStyle.ROSE -> wash(c,22f,59f,18f,25f,0xe8cc437e.toInt(),-27f)
                BlushStyle.CHIC -> wash(c,20f,56f,22f,12f,0xeee36848.toInt(),35f)
                BlushStyle.FROST -> wash(c,29f,55f,25f,18f,0xffff3c56.toInt())
                ContourStyle.NATURAL -> {
                    wash(c,25f,56f,18f,13f,light)
                    wash(c,15f,64f,11f,31f,dark,-16f)
                }
                ContourStyle.SCULPT -> {
                    wash(c,42f,45f,6f,25f,dark)
                    wash(c,33f,30f,20f,11f,dark)
                    wash(c,19f,66f,13f,28f,dark,-24f)
                }
                ContourStyle.GLOW -> {
                    wash(c,27f,53f,25f,22f,light)
                    wash(c,28f,55f,15f,9f,light)
                }
                ContourStyle.VFACE -> {
                    wash(c,23f,74f,11f,35f,dark,-35f)
                    wash(c,43f,48f,5f,23f,dark)
                }
                ContourStyle.YOUTH -> {
                    wash(c,28f,60f,16f,24f,light,-12f)
                    wash(c,14f,60f,12f,28f,dark)
                }
                else -> Unit
            }
            line(0xff704141.toInt(),2.2f)
            c.drawPath(Path().apply{moveTo(18f,32f);quadTo(25f,26f,40f,33f)},p)
            fill(Color.WHITE);c.drawOval(21f,37f,39f,45f,p)
            fill(0xff402431.toInt());c.drawCircle(31f,41f,4.6f,p)
            line(0xff402431.toInt(),2.4f)
            c.drawPath(Path().apply{moveTo(19f,39f);quadTo(30f,34f,39f,41f)},p)
            fill(Color.WHITE);c.drawCircle(32f,40f,1.4f,p)
            c.restore()
        }
        if(style==BlushStyle.FROST){
            wash(c,50f,59f,13f,10f,0xf5e72d4b.toInt())
            wash(c,50f,87f,15f,10f,0xbdef4c60.toInt())
        }
        if(style is ContourStyle){
            wash(c,50f,46f,5f,23f,light)
            if(style!=ContourStyle.SCULPT)wash(c,50f,17f,26f,17f,light)
            if(style==ContourStyle.GLOW || style==ContourStyle.VFACE)wash(c,50f,86f,14f,10f,light)
        }
        line(0x99915252.toInt(),1.6f)
        c.drawArc(44f,57f,56f,63f,15f,150f,false,p)
        fill(0xffc35060.toInt())
        c.drawPath(Path().apply{moveTo(37f,73f);quadTo(50f,69f,63f,73f);quadTo(50f,84f,37f,73f)},p)
    }

    private fun drawEye(c:Canvas,style:EyeStyle){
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
