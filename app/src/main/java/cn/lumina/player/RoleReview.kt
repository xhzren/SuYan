package cn.lumina.player

import android.content.Context
import android.app.AlertDialog
import android.graphics.BitmapFactory
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

/** Activity-owned confirmation screen. No persistence until the bottom
 * action is pressed. Both long lists and a landscape phone keep the actions. */
internal class RoleReview(ctx:Context,title:String,hint:String,cancel:()->Unit):LinearLayout(ctx){
    private val list=ctx.row(true)
    private val back=ctx.label("取消",15)
    private val confirm=ctx.label("确认保存",15,ink,true)

    init{
        orientation=VERTICAL
        setBackgroundColor(ink)
        gravity=Gravity.CENTER
        setPadding(ctx.dp(18),0,ctx.dp(18),ctx.dp(12))
        put(ctx.label(title,20,paper,true).apply{gravity=Gravity.CENTER_VERTICAL},F,56)
        put(ScrollView(ctx).apply{addView(list,F,W)},F,0,1f)
        list.put(ctx.label(hint,14,dim).apply{
            isSingleLine=false;gravity=Gravity.START;setLineSpacing(ctx.dp(4).toFloat(),1f)
        },F)
        list.gap(14)
        gap(10)
        put(ctx.row().apply{
            put(back.tap(tile,18){cancel()},0,48,1f)
            gap(12)
            put(confirm,0,48,1.6f)
        },F,W)
    }

    private fun picture(bytes:ByteArray)=ImageView(context).apply{
        scaleType=ImageView.ScaleType.FIT_CENTER
        background=context.shape(ink,12);clipToOutline=true
        setImageBitmap(BitmapFactory.decodeByteArray(bytes,0,bytes.size))
    }

    fun choices(draft:VideoDraft,save:(List<RoleImport.Choice>)->Unit){
        back.text="继续筛选"
        val tools=list.put(context.row(),F,44)
        val count=tools.put(context.label("",13,dim).apply{gravity=Gravity.START},0,42,1f)
        val clear=tools.put(context.label("清空勾选",13,accent,true),80,42)
        val warning=list.put(context.label("已选照片与新基准不匹配，请取消勾选后重选",13,pop).apply{isSingleLine=false},F)
        val refreshRows=mutableListOf<()->Unit>()
        fun refresh(){
            val n=draft.selected.size
            count.text="共 ${draft.items.size} 张 · 已选 $n / ${draft.room}"
            warning.visibility=if(draft.conflict)VISIBLE else GONE
            clear.isEnabled=n>0
            clear.alpha=if(n>0)1f else .4f
            confirm.text="保存 $n 张"
            confirm.isEnabled=draft.canSave
            confirm.alpha=if(draft.canSave)1f else .4f
            refreshRows.forEach{it()}
        }
        clear.tap{draft.clearChecks();refresh()}
        for(item in draft.items){
            val row=list.put(context.row().apply{background=context.shape(tile,18)},F,108)
            row.gap(10)
            val thumb=row.put(picture(item.avatar),84,84)
            row.gap(12)
            val data=row.put(context.row(true),0,W,1f)
            val frame=item.candidate
            val name=data.put(context.label("",15,paper,true).apply{gravity=Gravity.START},F)
            data.gap(6)
            val stamp=ClipTime.text(frame.timeMs,true)
            data.put(context.label(stamp,13,dim).apply{gravity=Gravity.START},F)
            data.gap(4)
            data.put(context.label("质量 ${(frame.quality*100).roundToInt()} / 100",12,dim).apply{gravity=Gravity.START},F)
            thumb.setOnClickListener{
                val dialog=AlertDialog.Builder(context)
                    .setTitle("${name.text}  $stamp")
                    .setView(picture(item.jpeg).apply{adjustViewBounds=true})
                    .setPositiveButton("返回选片",null).create()
                dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                dialog.show()
            }
            val box=row.put(CheckBox(context),48,48)
            refreshRows.add{
                val anchor=item===draft.anchor
                name.text=frame.ref.view.title+if(anchor)" · 基准" else ""
                name.setTextColor(if(anchor)accent else paper)
                thumb.contentDescription="查看整帧 ${name.text} $stamp"
                box.contentDescription="保存 ${name.text} $stamp"
                box.isChecked=draft.isChecked(item)
            }
            box.setOnClickListener{
                draft.toggle(item)?.let{Toast.makeText(context,it,Toast.LENGTH_SHORT).show()}
                refresh()
            }
            row.setOnClickListener{box.performClick()}
            list.gap(10)
        }
        confirm.tap(accent,18){if(draft.canSave)save(draft.selected)}
        refresh()
    }

    fun pair(pair:PhotoPair,images:Map<java.util.UUID,ByteArray>,save:()->Unit){
        val photos=list.put(context.row(),F,W)
        for((i,item) in listOf(pair.original,pair.beauty).withIndex()){
            if(i==1)photos.gap(10)
            val col=photos.put(context.row(true),0,W,1f)
            col.put(picture(images.getValue(item.info.id)),F,190)
            col.put(context.label(if(i==0)"原照" else "美颜照",14,if(i==0)dim else accent,true),F,40)
        }
        list.put(context.label(pair.summary(),14,paper).apply{
            isSingleLine=false;gravity=Gravity.START;setLineSpacing(context.dp(4).toFloat(),1f)
        },F)
        confirm.text="保存配对"
        confirm.tap(accent,18,action=save)
    }
}
