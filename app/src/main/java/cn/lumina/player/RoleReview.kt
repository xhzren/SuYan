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
    private val confirm=ctx.label("确认保存",15,ink,true)

    init{
        orientation=VERTICAL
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
            put(ctx.label("取消",15).tap(tile,18){cancel()},0,48,1f)
            gap(12)
            put(confirm,0,48,1.6f)
        },F,W)
    }

    private fun picture(bytes:ByteArray)=ImageView(context).apply{
        scaleType=ImageView.ScaleType.FIT_CENTER
        background=context.shape(ink,12);clipToOutline=true
        setImageBitmap(BitmapFactory.decodeByteArray(bytes,0,bytes.size))
    }

    fun choices(items:List<RoleImport.Choice>,creating:Boolean,save:(List<RoleImport.Choice>)->Unit){
        val checks=mutableListOf<CheckBox>()
        fun refresh(){
            val count=checks.count{it.isChecked}
            confirm.text="保存 $count 张"
            confirm.isEnabled=count>0
            confirm.alpha=if(count>0)1f else .4f
        }
        for((i,item) in items.withIndex()){
            val row=list.put(context.row().apply{background=context.shape(tile,18)},F,108)
            row.gap(10)
            val thumb=row.put(picture(item.avatar),84,84)
            row.gap(12)
            val data=row.put(context.row(true),0,W,1f)
            val frame=item.candidate
            val anchor=creating && i==0
            val name=frame.ref.view.title+if(anchor)" · 基准" else ""
            data.put(context.label(name,15,if(anchor)accent else paper,true).apply{gravity=Gravity.START},F)
            data.gap(6)
            val stamp=ClipTime.text(frame.timeMs,true)
            data.put(context.label(stamp,13,dim).apply{gravity=Gravity.START},F)
            data.gap(4)
            data.put(context.label("质量 ${(frame.quality*100).roundToInt()} / 100",12,dim).apply{gravity=Gravity.START},F)
            thumb.contentDescription="查看整帧 $name $stamp"
            thumb.setOnClickListener{
                val dialog=AlertDialog.Builder(context)
                    .setTitle("$name  $stamp")
                    .setView(picture(item.jpeg).apply{adjustViewBounds=true})
                    .setPositiveButton("返回选片",null).create()
                dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                dialog.show()
            }
            val box=row.put(CheckBox(context).apply{
                isChecked=true;isEnabled=!anchor;contentDescription="保存 $name $stamp"
                setOnCheckedChangeListener{_,_->refresh()}
            },48,48)
            checks+=box
            if(!anchor)row.setOnClickListener{box.toggle()}
            list.gap(10)
        }
        confirm.tap(accent,18){save(items.filterIndexed{i,_->checks[i].isChecked})}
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
