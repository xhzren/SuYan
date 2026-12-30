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
    ctx:Context, private val page:BeautyPage, private val levels:MakeupLevels,
    private val current:()->Controls, private val preset:()->String,
    private val change:(String,Controls)->Unit, private val save:()->Unit, done:()->Unit
):LinearLayout(ctx) {
    companion object { const val HEIGHT=192 }
    private val options=FrameLayout(ctx)
    private val tabStrip=HorizontalScrollView(ctx).apply {
        isFillViewport=true
        isHorizontalScrollBarEnabled=false
        isHorizontalFadingEdgeEnabled=true
        setFadingEdgeLength(ctx.dp(10))
    }
    private val slot get()=MakeupSlot.entries.find{it.title==page.tab}
    private val tabs=mutableMapOf<String,TextView>()
    private val choices=mutableMapOf<String,View>()
    private val title=ctx.label("",13,paper,true).fit()
    private val number=ctx.label("",14,accent,true)
    private val slider=StrengthBar(ctx)
    private val look get()=current().look
    private val reset=ctx.symbol("reset","恢复高级设置",dim,18)
    private val roleChanged:()->Unit={open(page.tab,page.key)}

    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        RoleStore.watch(context,roleChanged)
        roleChanged()
    }
    override fun onDetachedFromWindow(){
        RoleStore.unwatch(roleChanged)
        super.onDetachedFromWindow()
    }

    init {
        orientation=VERTICAL
        isClickable=true
        val rail=ctx.row()
        rail.put(title,70,44)
        rail.put(slider,0,46,1f)
        rail.put(number,34,44)
        rail.put(reset.tap {
            applyPreset(Look.defaultName)
            open("风格")
        },40,44)
        put(rail,F,48)
        put(options,F,94)
        val nav=ctx.row()
        val tabLine=ctx.row()
        for(name in listOf("风格","智能","美白")+MakeupSlot.entries.map{it.title}+Knob.sections.keys){
            val text=ctx.label(name,14,paper,true).fit()
            tabs[name]=text
            text.tap{open(name)}
            tabLine.put(text,48,46,1f)
        }
        tabStrip.addView(tabLine)
        nav.put(tabStrip,0,46,1f)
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
                    slot?.let{levels.record(next,it)}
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

    private fun open(requested:String,key:Knob?=null){
        val book=RoleStore.book
        val role=book?.current
        val plan=role?.plans?.active
        val tab=if(plan!=null && requested!="智能" && requested!="美白")"风格" else requested
        reset.visibility=if(plan==null)VISIBLE else INVISIBLE
        page.tab=tab
        val module=slot
        page.key=when{
            tab=="风格" || tab=="智能" -> null
            tab=="美白" -> if(plan==null)Knob.LIGHT else null
            module!=null -> module.knob
            else -> key ?: Knob.sections.getValue(tab).first()
        }
        tabs.forEach{(name,text)->
            text.visibility=if(plan==null || name=="风格" || name=="智能" || name=="美白")VISIBLE else GONE
            text.text=if(plan!=null && name=="风格")"方案" else name
            val selected=name==tab
            text.isSelected=selected
            text.setTextColor(if(selected)accent else dim)
            text.background=if(selected)context.shape(plum,18) else null
        }
        val active=tabs.getValue(tab)
        tabStrip.post {
            if(page.tab==tab){
                val x=tabStrip.scrollX
                if(active.left<x || active.right>x+tabStrip.width)
                    tabStrip.scrollTo(active.left-(tabStrip.width-active.width)/2,0)
            }
        }
        choices.clear()
        options.removeAllViews()
        when{
            tab=="美白"->options.addView(WhiteningPanel(context,plan!=null),F,F)
            tab=="智能"->options.addView(EnhancementPanel(context),F,F)
            plan!=null->{
                val line=context.row(true)
                line.put(context.label(role.name+" · "+plan.style.title+"  ·  在角色详情微调",13,paper,true),F,40)
                line.put(context.label("停用方案，跟随播放器风格",13,accent,true).tap(plum,18){
                    val updated=role.copy(plans=role.plans.pause())
                    RoleStore.update(book,book.save(updated,false)){ok->
                        if(!ok)Toast.makeText(context,"保存失败，请重试",Toast.LENGTH_SHORT).show()
                    }
                },220,40)
                options.addView(line,F,F)
            }
            tab=="风格" || module!=null->tiles(module)
            else->grid(tab)
        }
        refresh()
    }

    private fun tiles(module:MakeupSlot?){
        val line=context.row()
        fun tile(name:String,style:MakeupStyle?,action:()->Unit){
            val item=PreviewTile(context,name,style)
            item.setOnClickListener{action();refresh()}
            line.put(item,if(module!=null)50 else 60,90,1f)
            choices[name]=item
        }
        if(module!=null){
            for(style in module.options)tile(style.title,style){
                if(look.makeup[module]!=style){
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
        choices[if(module!=null)look.makeup[module].title else preset()]?.let{item->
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
                    val link=MakeupSlot.forKnob(key)
                    val label=when{
                        key==Knob.LIGHT->"美白  ›"
                        link!=null->link.title+"  ›"
                        else->look.label(key)
                    }
                    val button=context.label(label,13).fit()
                    button.setOnClickListener{
                        if(key==Knob.LIGHT)open("美白")
                        else if(link!=null)open(link.title)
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
        val style=slot?.let{look.makeup[it]}
        val selected=style?.title ?: k?.name ?: preset()
        for((name,item) in choices){
            item.isSelected=name==selected
            if(item is TextView){
                item.setTextColor(if(item.isSelected)accent else paper)
                item.background=context.shape(if(item.isSelected)plum else tile,12,if(item.isSelected)accent else 0)
            }
        }
        val off=style?.code==0
        title.text=if(off)"无"+page.tab else look.label(k)
        val value=if(k==null)current().amount else (look.strength(k)*100).roundToInt()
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
internal class StrengthBar(ctx:Context):SeekBar(ctx){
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
