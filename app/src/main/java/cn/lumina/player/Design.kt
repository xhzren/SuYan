package cn.lumina.player

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.*
import android.widget.*
import android.text.TextUtils
import kotlin.math.*

val ink=0xff100f17.toInt()
val paper=0xfff8f6ff.toInt()
val dim=0xffa5a1b6.toInt()
val plum=0xff251f37.toInt()
val accent=0xffc3a7ff.toInt()
val pop=0xffe9c2fe.toInt()
val tile=0xff23212e.toInt()
const val F=-1
const val W=-2
fun Context.dp(n:Int)=if(n<0)n else (n*resources.displayMetrics.density).roundToInt()
fun Context.row(vertical:Boolean=false)=LinearLayout(this).apply{
    orientation=if(vertical)LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
    gravity=Gravity.CENTER
}
fun <T:View> LinearLayout.put(child:T,w:Int=W,h:Int=W,weight:Float=0f):T{
    addView(child,LinearLayout.LayoutParams(context.dp(w),context.dp(h),weight));return child
}
fun LinearLayout.gap(n:Int=0){
    val v=orientation==LinearLayout.VERTICAL
    put(Space(context),if(v) 1 else n,if(v)n else 1,if(n==0)1f else 0f)
}
fun Context.label(s:String,size:Int=14,c:Int=paper,bold:Boolean=false)=TextView(this).apply{
    text=s;textSize=size.toFloat();setTextColor(c);gravity=Gravity.CENTER
    includeFontPadding=false;isSingleLine=true;ellipsize=TextUtils.TruncateAt.END
    if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.BOLD)
}
fun Context.shape(c:Int,r:Int=22,border:Int=0)=GradientDrawable().apply{
    cornerRadius=dp(r).toFloat();setColor(c)
    if(border!=0)setStroke(dp(1),border)
}
fun <T:View>T.tap(c:Int=0,r:Int=22,stroke:Int=0,action:()->Unit):T {
    background=RippleDrawable(ColorStateList.valueOf(0x2cffffff),context.shape(c,r,stroke),context.shape(-1,r))
    setOnClickListener{action()};return this
}
fun Context.symbol(name:String,desc:String,tint:Int=paper,n:Int=23)=Symbol(this,name,tint,n).apply{contentDescription=desc}
internal fun Symbol.showComparison(mode:Comparison){
    tint=if(mode==Comparison.OFF)paper else accent
    glyph=if(mode==Comparison.DUAL)"dual" else "split"
    contentDescription="对比 · ${mode.title}，点按切换到${mode.next().title}"
}

class Symbol(ctx:Context,name:String,color:Int,private val n:Int):View(ctx) {
    var glyph=name
        set(v){field=v;invalidate()}
    var tint=color
        set(v){field=v;invalidate()}
    private val p=Paint(3).apply{strokeWidth=1.75f;strokeJoin=Paint.Join.ROUND;strokeCap=Paint.Cap.ROUND}
    override fun onDraw(c:Canvas){
        val size=context.dp(n).toFloat();c.translate((width-size)/2,(height-size)/2);c.scale(size/24,size/24)
        p.style=Paint.Style.STROKE;p.color=tint
        fun lines(vararg pt:Int){val a=Path();a.moveTo(pt[0].toFloat(),pt[1].toFloat());for(i in 2 until pt.size step 2)a.lineTo(pt[i].toFloat(),pt[i+1].toFloat());c.drawPath(a,p)}
        fun seg(a:Int,b:Int,d:Int,e:Int)=lines(a,b,d,e)
        when(glyph){
            "settings"->{
                for(i in 0..2){
                    val y=5+i*7;val x=if(i==1)15 else 9
                    seg(3,y,x-3,y);seg(x+3,y,21,y)
                    c.drawCircle(x.toFloat(),y.toFloat(),2.5f,p)
                }
            }
            "role"->{
                c.drawCircle(12f,7.5f,4f,p)
                c.drawPath(Path().apply{moveTo(3f,21f);cubicTo(3f,11f,21f,11f,21f,21f);close()},p)
            }
            "back"->lines(15,5,8,12,15,19)
            "next"->lines(9,6,15,12,9,18)
            "exit"->{seg(6,6,18,18);seg(6,18,18,6)}
            "folder"->{c.drawPath(Path().apply{
                moveTo(2f,6f);quadTo(2f,4f,4f,4f);lineTo(9f,4f);lineTo(12f,7f);lineTo(20f,7f);quadTo(22f,7f,22f,9f)
                lineTo(22f,18f);quadTo(22f,20f,20f,20f);lineTo(4f,20f);quadTo(2f,20f,2f,18f);close()
            },p);seg(3,10,21,10)}
            "link"->{c.rotate(-45f,12f,12f);seg(8,12,16,12)
                c.drawArc(1f,7.5f,10f,16.5f,90f,180f,false,p)
                c.drawArc(14f,7.5f,23f,16.5f,270f,180f,false,p)
                for(y in listOf(7.5f,16.5f)){c.drawLine(5.5f,y,10f,y,p);c.drawLine(14f,y,18.5f,y,p)}}
            "grip"->{
                p.style=Paint.Style.FILL
                for(x in 9..15 step 6)for(y in 6..18 step 6)c.drawCircle(x.toFloat(),y.toFloat(),1.6f,p)
            }
            "overlay"->{c.drawRoundRect(2f,4f,22f,20f,3f,3f,p);p.style=Paint.Style.FILL;c.drawRoundRect(11f,10f,19f,17f,1.5f,1.5f,p)}
            "minimize"->seg(5,12,19,12)
            "info"->{c.drawCircle(12f,12f,9f,p);seg(12,11,12,16);p.strokeWidth=2.4f;c.drawPoint(12f,7.6f,p);p.strokeWidth=1.75f}
            "play"->{p.style=Paint.Style.FILL_AND_STROKE;lines(6,4,20,12,6,20,6,4)}
            "pause"->{p.style=Paint.Style.FILL;c.drawRoundRect(5f,4f,10f,20f,1.3f,1.3f,p);c.drawRoundRect(14f,4f,19f,20f,1.3f,1.3f,p)}
            "dual"->{c.drawRoundRect(2f,4f,10f,20f,2f,2f,p);p.style=Paint.Style.FILL;c.drawRoundRect(14f,4f,22f,20f,2f,2f,p)}
            "export"->{lines(3,15,3,20,21,20,21,15);lines(7,8,12,3,17,8);seg(12,3,12,15)}
            "split"->{c.drawRoundRect(2.5f,4f,21.5f,20f,3f,3f,p);seg(12,2,12,22);p.style=Paint.Style.FILL;c.drawRoundRect(5f,6.5f,10f,17.5f,1f,1f,p)}
            "expand"->{repeat(4){lines(4,9,4,4,9,4);c.rotate(90f,12f,12f)}}
            "shrink"->{repeat(4){lines(3,9,9,9,9,3);c.rotate(90f,12f,12f)}}
            "time"->{c.drawCircle(12f,12f,9f,p);lines(12,7,12,12,16,14)}
            "beauty"->{c.drawPath(Path().apply{moveTo(10f,4f);quadTo(11f,12f,18f,13f);quadTo(11f,14f,10f,22f);quadTo(9f,14f,2f,13f);quadTo(9f,12f,10f,4f)},p);seg(19,2,19,8);seg(16,5,22,5)}
            "reset"->{c.drawArc(4f,4f,20f,20f,-135f,284f,false,p);lines(6,2,6,7,11,7)}
        }
    }
}
fun Context.action(text:String,icon:String,primary:Boolean,onTap:()->Unit):View{
    val fg=if(primary) ink else paper
    return row().apply {
        put(symbol(icon,text,fg,21),26,36);gap(9)
        put(label(text,16,fg,true),W,42)
        tap(if(primary)accent else tile,28,if(primary)0 else 0x13ffffff,onTap)
        contentDescription=text;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }
}

// Iridescent aperture. All paths are drawn at display resolution, with no network assets.
class Halo(ctx:Context):View(ctx){
    override fun onDraw(c:Canvas){
        val unit=min(width/340f,height/270f)
        c.translate(width/2f,height/2f);c.scale(unit,unit)
        val p=Paint(Paint.ANTI_ALIAS_FLAG)
        fun disc(radius:Float,c1:Int,c2:Int,x:Float=0f,y:Float=0f){
            p.shader=RadialGradient(x,y,radius,c1,c2,Shader.TileMode.CLAMP)
            c.drawCircle(x,y,radius,p);p.shader=null
        }
        disc(162f,0x504436a4,0x004538b4)
        disc(100f,0x45fd93c7,0x00c24295,36f,-22f)
        val ribbon=Path()
        for(i in 0..65){
            val f=i/65f
            c.save()
            c.rotate(112f*f-56f)
            ribbon.reset()
            ribbon.addOval(-105f+f*24,-56f-f*26,105f-f*24,56f+f*26,Path.Direction.CW)
            p.style=Paint.Style.STROKE
            p.strokeWidth=if(i%13==0)1.1f else .75f
            p.shader=SweepGradient(0f,0f,intArrayOf(0x0f8575ff,0x80b990ff.toInt(),0xc6a3dfff.toInt(),0x38765afd,0x94ffbada.toInt(),0x0f8575ff),null)
            c.drawPath(ribbon,p)
            c.restore()
        }
        p.shader=null
        p.strokeWidth=.75f;p.color=0x42cab2f8
        c.save();c.rotate(-29f);c.drawOval(-145f,-55f,145f,55f,p);c.restore()
        p.style=Paint.Style.FILL
        disc(66f,0xff443169.toInt(),0xcc211a40.toInt())
        p.shader=LinearGradient(-44f,-48f,20f,66f,0x8affd5f5.toInt(),0x035772ff,Shader.TileMode.CLAMP)
        c.drawCircle(0f,0f,64f,p)
        p.shader=null;p.style=Paint.Style.STROKE;p.color=0x9fedd3ff.toInt()
        c.drawCircle(0f,0f,64f,p)
        p.style=Paint.Style.FILL
        p.shader=LinearGradient(0f,-29f,0f,27f,-1,0xffd3c1ff.toInt(),Shader.TileMode.CLAMP)
        c.drawPath(Path().apply{
            moveTo(-15f,-24f);quadTo(-15f,-32f,-7f,-28f);lineTo(32f,-5f)
            quadTo(40f,0f,32f,5f);lineTo(-7f,28f);quadTo(-15f,32f,-15f,24f);close()
        },p)
        p.shader=null
        fun star(x:Float,y:Float,r:Float,color:Int){
            c.save();c.translate(x,y);p.color=color
            val path=Path();path.moveTo(0f,-r)
            path.quadTo(.13f*r,-r*.13f,r,0f);path.quadTo(r*.13f,r*.13f,0f,r)
            path.quadTo(-.13f*r,.13f*r,-r,0f);path.quadTo(-.13f*r,-.13f*r,0f,-r)
            c.drawPath(path,p);c.restore()
        }
        star(105f,-72f,10f,pop);star(118f,-56f,4f,paper)
        star(-113f,63f,7f,accent);star(-103f,-75f,3f,paper)
        p.color=pop;c.drawCircle(-86f,-90f,2f,p);c.drawCircle(119f,47f,2f,p)
    }
}
