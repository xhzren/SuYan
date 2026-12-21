package cn.lumina.player

import android.content.Context
import android.content.res.ColorStateList
import android.view.*
import android.widget.*

internal fun Context.debugPrefs()=getSharedPreferences("debug-display",Context.MODE_PRIVATE)
internal fun Context.debugOptions()=DebugOptions.decode(debugPrefs().getInt("options",0))

// The same page is used in the home screen, the player sheet and the
// projection menus. Only display preferences are written to disk.
@Suppress("DEPRECATION")
internal class DebugPanel(ctx:Context,done:()->Unit):LinearLayout(ctx){
    private var binding=false
    private var options=ctx.debugOptions()
    private val count=ctx.label("",12,accent)
    private val master=toggle("调试显示"){save(options.master(it))}
    private val switches=mutableMapOf<Diagnostic,Switch>()
    private val corners=mutableListOf<TextView>()
    private val list=ctx.row(true)

    private fun toggle(title:String,change:(Boolean)->Unit)=Switch(context).apply{
        contentDescription=title
        val states=arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf())
        thumbTintList=ColorStateList(states,intArrayOf(accent,dim))
        trackTintList=ColorStateList(states,intArrayOf(0xff7754a8.toInt(),0xff444150.toInt()))
        setOnCheckedChangeListener{_,checked->if(!binding)change(checked)}
    }
    private fun save(next:DebugOptions){
        options=next
        context.debugPrefs().edit().putInt("options",next.encode()).apply()
        refresh()
    }
    private fun refresh(){
        binding=true
        master.isChecked=options.active
        val n=Integer.bitCount(options.bits)
        count.text=when{
            options.active->"已开启 $n 项"
            n>0->"已暂停 · 保留 $n 项"
            else->"默认关闭"
        }
        for((item,control) in switches)control.isChecked=options.selected(item)
        binding=false
        corners.forEachIndexed{i,v->
            v.isSelected=i==options.corner
            v.background=context.shape(if(v.isSelected)accent else tile,12)
            v.setTextColor(if(v.isSelected)ink else paper)
        }
    }
    private fun heading(text:String){
        list.gap(14)
        list.put(context.label(text,13,accent,true).apply{gravity=Gravity.CENTER_VERTICAL},F,34)
    }
    private fun group(title:String,items:List<Diagnostic>){
        heading(title)
        val block=list.put(context.row(true).apply{background=context.shape(tile,18)},F,W)
        for(item in items){
            val sw=toggle(item.title){save(options.change(item,it))}
            switches[item]=sw
            val row=block.put(context.row().tap{sw.performClick()},F,W)
            row.setPadding(context.dp(14),context.dp(9),context.dp(10),context.dp(9))
            if(item.color!=0){
                row.put(View(context).apply{background=context.shape(item.color,5)},9,9)
                row.gap(10)
            }
            val texts=row.put(context.row(true),0,W,1f)
            texts.put(context.label(item.title,15,paper,true).apply{gravity=Gravity.START},F,W)
            texts.gap(4)
            texts.put(context.label(item.note,12,dim).apply{setSingleLine(false);gravity=Gravity.START},F,W)
            row.put(sw,W,40)
        }
    }
    init{
        orientation=VERTICAL
        isClickable=true
        background=ctx.shape(ink,22)
        val bar=put(ctx.row(),F,54)
        bar.gap(16)
        bar.put(ctx.label("调试设置",19,paper,true).apply{gravity=Gravity.CENTER_VERTICAL},0,46,1f)
        bar.put(ctx.label("完成",15,accent,true).tap{done()},62,46)
        val scroller=put(ScrollView(ctx).apply{isVerticalScrollBarEnabled=false},F,0,1f)
        scroller.addView(list,F,W)
        list.setPadding(ctx.dp(14),ctx.dp(4),ctx.dp(14),ctx.dp(20))
        val header=list.put(ctx.row().tap(plum,18){master.performClick()},F,68)
        header.gap(16)
        val titles=header.put(ctx.row(true),0,W,1f)
        titles.put(ctx.label("调试显示",16,paper,true).apply{gravity=Gravity.START},F,W)
        titles.gap(4);count.gravity=Gravity.START;titles.put(count,F,W)
        header.put(master,W,44);header.gap(12)
        list.gap(10)
        val actions=list.put(ctx.row(),F,40)
        for((i,pair) in listOf("常用" to DebugOptions.common,"全选" to DebugOptions.all,"清空" to 0).withIndex()){
            if(i>0)actions.gap(8)
            actions.put(ctx.label(pair.first,14,accent,true).tap(tile,13){
                save(options.copy(bits=pair.second,enabled=pair.second!=0))
            },0,40,1f)
        }
        val items=Diagnostic.entries
        group("捕捉与跟踪",items.filter{it.bit<Diagnostic.MASK.bit})
        group("处理区域",items.filter{it.bit in Diagnostic.MASK.bit..Diagnostic.EDGES.bit})
        group("实时数据",items.filter{it.bit>=Diagnostic.DETECTION.bit})
        heading("数据显示位置")
        val placement=list.put(ctx.row(),F,40)
        listOf("自动","左上","右上","左下","右下").forEachIndexed{i,title->
            if(i>0)placement.gap(6)
            corners+=placement.put(ctx.label(title,13,paper,true).apply{
                setOnClickListener{save(options.copy(corner=i))}
            },0,38,1f)
        }
        list.gap(14)
        list.put(ctx.label("播放器和悬浮美颜共用设置。图形随画面更新，数据只在本机显示。开启较多图层可能增加耗电。",12,dim).apply{
            setSingleLine(false);gravity=Gravity.START;setLineSpacing(ctx.dp(4).toFloat(),1f)
        },F,W)
        refresh()
    }
}
