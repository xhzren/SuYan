package cn.lumina.player

import android.content.Context
import android.graphics.*
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.*
import kotlin.math.roundToInt

// Keep the active page when the player rebuilds the controls on rotation.
class BeautyPage {
    var tab="风格"
    var key:Knob?=null
}

class BeautyPanel(
    ctx:Context, private val page:BeautyPage, private val levels:EyeLevels,
    private val current:()->Controls, private val preset:()->String,
    private val change:(String,Controls)->Unit, private val save:()->Unit, done:()->Unit
):LinearLayout(ctx) {
    companion object { const val HEIGHT=192 }
    private val options=FrameLayout(ctx)
    private val tabs=mutableMapOf<String,TextView>()
    private val choices=mutableMapOf<String,View>()
    private val title=ctx.label("",13,paper,true).fit()
    private val number=ctx.label("",14,accent,true)
    private val slider=StrengthBar(ctx)
    private val look get()=current().look

    init {
        orientation=VERTICAL
        isClickable=true
        val rail=ctx.row()
        rail.put(title,70,44)
        rail.put(slider,0,46,1f)
        rail.put(number,34,44)
        rail.put(ctx.symbol("reset","恢复高级设置",dim,18).tap {
            applyPreset(Look.defaultName)
            open("风格")
        },40,44)
        put(rail,F,48)
        put(options,F,94)
        val nav=ctx.row()
        for(name in listOf("风格","眼妆")+Knob.sections.keys){
            val text=ctx.label(name,14,paper,true).fit()
            tabs[name]=text
            text.tap{open(name)}
            nav.put(text,0,46,1f)
        }
        nav.gap(5)
        nav.put(ctx.label("完成",13,ink,true).tap(accent,18){done()},48,36)
        put(nav,F,50)
        slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar:SeekBar,position:Int,fromUser:Boolean){
                if(!fromUser)return
                val k=page.key
                val value=position
                if(k==null)change(preset(),current().copy(amount=value,on=true))
                else {
                    val next=look.edit(k.ordinal,value/100f)
                    if(k==Knob.SHADOW)levels.record(next)
                    change("自定",current().copy(look=next,on=true))
                }
                number.text=value.toString()
                if(!bar.isPressed)save()
            }
            override fun onStartTrackingTouch(bar:SeekBar){}
            override fun onStopTrackingTouch(bar:SeekBar){save()}
        })
        open(page.tab,page.key)
    }

    private fun TextView.fit()=apply {
        setHorizontallyScrolling(false)
        setAutoSizeTextTypeUniformWithConfiguration(10,13,1,TypedValue.COMPLEX_UNIT_SP)
    }

    private fun applyPreset(name:String){
        change(name,current().copy(look=Look.looks.getValue(name),amount=100,on=true))
        save()
    }

    private fun open(tab:String,key:Knob?=null){
        page.tab=tab
        page.key=when(tab){
            "风格"->null
            "眼妆"->Knob.SHADOW
            else->key ?: Knob.sections.getValue(tab).first()
        }
        tabs.forEach{(name,text)->
            val selected=name==tab
            text.isSelected=selected
            text.setTextColor(if(selected)accent else dim)
            text.background=if(selected)context.shape(plum,18) else null
        }
        choices.clear()
        options.removeAllViews()
        when(tab){
            "风格"->tiles(false)
            "眼妆"->tiles(true)
            else->grid(tab)
        }
        refresh()
    }

    private fun tiles(eyes:Boolean){
        val line=context.row()
        fun tile(name:String,style:EyeStyle?,action:()->Unit){
            val item=PreviewTile(context,name,style)
            item.setOnClickListener{action();refresh()}
            line.put(item,if(eyes)54 else 60,90,1f)
            choices[name]=item
        }
        if(eyes){
            for(style in EyeStyle.entries)tile(style.title,style){
                if(look.eye!=style){
                    val next=levels.select(look,style)
                    change("自定",current().copy(look=next,on=true))
                    save()
                }
            }
        }else{
            for(name in Look.looks.keys)tile(name,null){applyPreset(name)}
        }
        val strip=HorizontalScrollView(context).apply {
            isFillViewport=true
            isHorizontalScrollBarEnabled=false
            addView(line)
        }
        options.addView(strip,F,F)
        choices[if(eyes)look.eye.title else preset()]?.let{item->
            strip.post{strip.scrollTo(item.left-(strip.width-item.width)/2,0)}
        }
    }

    private fun grid(tab:String){
        val grid=context.row(true)
        val keys=Knob.sections.getValue(tab)
        repeat(2){y->
            val line=context.row()
            repeat(4){x->
                val key=keys.getOrNull(4*y+x)
                if(x!=0)line.gap(4)
                if(key==null)line.gap() else{
                    val button=context.label(if(key==Knob.SHADOW)"眼妆  ›" else look.label(key),13).fit()
                    button.setOnClickListener{
                        if(key==Knob.SHADOW)open("眼妆")
                        else {page.key=key;refresh()}
                    }
                    choices[key.name]=button
                    line.put(button,0,40,1f)
                }
            }
            grid.put(line,F,46)
        }
        options.addView(grid,F,F)
    }

    private fun refresh(){
        val k=page.key
        val selected=when(page.tab){
            "风格"->preset()
            "眼妆"->look.eye.title
            else->k?.name
        }
        for((name,item) in choices){
            item.isSelected=name==selected
            if(item is TextView){
                item.setTextColor(if(item.isSelected)accent else paper)
                item.background=context.shape(if(item.isSelected)plum else tile,12,if(item.isSelected)accent else 0)
            }
        }
        val off=k==Knob.SHADOW && look.eye==EyeStyle.NONE
        title.text=if(off)"无眼妆" else look.label(k)
        val value=if(k==null)current().amount else (look.values()[k.ordinal]*100).roundToInt()
        number.text=value.toString()
        slider.contentDescription=title.text
        slider.isEnabled=!off
        slider.alpha=if(off).32f else 1f
        slider.min=k?.min ?: 0
        slider.max=k?.max ?: 100
        slider.progress=value
    }
}

// Use the platform SeekBar for taps, dragging, keys and accessibility. Draw a
// zero-centred fill for signed controls without changing the touch mapping.
private class StrengthBar(ctx:Context):SeekBar(ctx){
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND}
    init {
        background=null
        thumb=null
        progressDrawable=null
        setPadding(ctx.dp(12),0,ctx.dp(12),0)
        layoutDirection=LAYOUT_DIRECTION_LTR
    }
    override fun onDraw(canvas:Canvas){
        val y=height*.5f
        val left=paddingLeft.toFloat()
        val right=(width-paddingRight).toFloat()
        fun at(n:Int)=left+(right-left)*(n-min)/(max-min).coerceAtLeast(1)
        val zero=at(0)
        val x=at(progress)
        pen.strokeWidth=context.dp(4).toFloat()
        pen.color=0xff423e50.toInt()
        canvas.drawLine(left,y,right,y,pen)
        pen.color=accent
        canvas.drawLine(zero,y,x,y,pen)
        if(min<0)canvas.drawCircle(zero,y,context.dp(3).toFloat(),pen)
        pen.color=0x48c3a7ff
        canvas.drawCircle(x,y,context.dp(if(isPressed)12 else 10).toFloat(),pen)
        pen.color=paper
        canvas.drawCircle(x,y,context.dp(7).toFloat(),pen)
    }
}
