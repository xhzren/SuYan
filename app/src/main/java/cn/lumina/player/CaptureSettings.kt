package cn.lumina.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.*
import android.widget.*

internal const val ROLE_CAPTURE="allow-role-capture"
internal const val OVERLAY_CAPTURE="allow-overlay-capture"
internal fun protectionFlags(allowed:Boolean)=if(allowed)0 else WindowManager.LayoutParams.FLAG_SECURE
internal fun Context.captureFlags(overlay:Boolean=false):Int{
    val key=if(overlay)OVERLAY_CAPTURE else ROLE_CAPTURE
    return protectionFlags(debugPrefs().getBoolean(key,false))
}
internal val Sharing.delayKey get()="delay-"+name
internal fun Context.captureDelay(mode:Sharing)=
    mode.validDelay(debugPrefs().getInt(mode.delayKey,mode.defaultDelay))

internal class DelayPanel(ctx:Context,initial:Sharing):LinearLayout(ctx){
    private val prefs=ctx.debugPrefs()
    private var mode=initial
    private val modes=linkedMapOf<Sharing,TextView>()
    private val buttons=linkedMapOf<Int,TextView>()
    private val value=ctx.label("",21,accent,true)
    private val bar=StrengthBar(ctx).apply{max=MAX_DELAY;contentDescription="悬浮预览延迟，毫秒"}
    private fun line(text:String)=context.label(text,12,dim).apply{
        setSingleLine(false);gravity=Gravity.START;setLineSpacing(context.dp(3).toFloat(),1f)
    }
    private fun mark(v:TextView,on:Boolean){
        v.isSelected=on
        v.background=context.shape(if(on)accent else tile,12)
        v.setTextColor(if(on)ink else paper)
    }
    private fun show(ms:Int){
        value.text=if(ms<0)"自动 · 一帧" else "$ms ms"
        buttons.forEach{(n,v)->mark(v,n==ms)}
        modes.forEach{(m,v)->mark(v,m==mode)}
        bar.progress=if(ms<0)33 else ms
    }
    private fun save(ms:Int){
        prefs.edit().putInt(mode.delayKey,ms).apply()
        show(ms)
    }
    private fun exact(host:Activity){
        val field=EditText(host).apply{
            inputType=InputType.TYPE_CLASS_NUMBER
            setText(bar.progress.toString());selectAll()
        }
        val dialog=AlertDialog.Builder(host).setTitle("延迟时间（0～2000 毫秒）")
            .setView(field).setNegativeButton("取消",null).setPositiveButton("确定",null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val n=field.text.toString().toIntOrNull()
            if(n==null || n !in 0..MAX_DELAY)field.error="请输入 0～2000 的整数"
            else{save(n);dialog.dismiss()}
        }
    }
    init{
        orientation=VERTICAL
        val choices=listOf(Sharing.IN_PLACE to "高清 · 免 Root",Sharing.ROOT_PRIORITY to "高清 · Root",
            Sharing.APP_REGION to "应用框选",Sharing.APP to "直接预览",Sharing.SCREEN_REGION to "兼容框选")
        for(group in listOf(choices.take(2),choices.drop(2))){
            val row=put(ctx.row(),F,44)
            for((m,title) in group){
                if(row.childCount>0)row.gap(6)
                modes[m]=row.put(ctx.label(title,13).tap{mode=m;show(ctx.captureDelay(mode))},0,38,1f)
            }
        }
        gap(6)
        val controls=put(ctx.row(),F,48)
        controls.put(ctx.label("− 1",14,accent).tap(plum,12){save((bar.progress-1).coerceAtLeast(0))},56,38)
        controls.put(value,0,46,1f)
        controls.put(ctx.label("+ 1",14,accent).tap(plum,12){save((bar.progress+1).coerceAtMost(MAX_DELAY))},56,38)
        if(ctx is Activity){
            value.contentDescription="输入延迟毫秒数"
            value.tap{exact(ctx)}
        }
        put(bar,F,42)
        for(group in listOf(listOf(0,33,100,200),listOf(500,1000,2000))){
            val row=put(ctx.row(),F,44)
            for(n in group){
                if(row.childCount>0)row.gap(6)
                buttons[n]=row.put(ctx.label(if(n==0)"无缓冲" else "$n",13).tap{save(n)},0,38,1f)
            }
        }
        put(ctx.label("恢复此模式默认值",13,accent).tap{save(mode.defaultDelay)},F,44)
        put(line("各模式独立保存，调节后重新缓冲。"+(if(ctx is Activity)"点数值可输入毫秒。" else "")+
            "声音由原应用播放，延迟 1000 毫秒时声音会提前约 1 秒。长延迟会占用更多显存，空间不足时会降低缓冲帧率。"),F,W)
        var dragging=false
        bar.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onStartTrackingTouch(v:SeekBar){dragging=true}
            override fun onStopTrackingTouch(v:SeekBar){dragging=false;save(v.progress)}
            override fun onProgressChanged(v:SeekBar,n:Int,user:Boolean){
                if(user){if(dragging)show(n) else save(n)}
            }
        })
        show(ctx.captureDelay(mode))
    }
}

internal fun Context.localBufferSeconds()=bufferSeconds(debugPrefs().getInt(LOCAL_BUFFER,0))

internal class LocalBufferPanel(ctx:Context):LinearLayout(ctx){
    private val choices=linkedMapOf<Int,TextView>()
    private val hint=ctx.label("",13,dim).apply{
        setSingleLine(false);gravity=Gravity.START;setLineSpacing(ctx.dp(3).toFloat(),1f)
    }
    private fun choose(n:Int){
        choices.forEach{(seconds,v)->
            val active=n==seconds
            v.isSelected=active
            v.background=context.shape(if(active)accent else tile,13)
            v.setTextColor(if(active)ink else paper)
        }
        hint.text=if(n==0)"优先流畅播放和调节美颜时，建议用实时播放。美颜边缘处理在两种模式下都生效。"
            else "先逐帧处理 $n 秒视频再播放。加长缓冲会增加起播等待，不能加快处理。若音画经常停下等待，建议切回实时播放。"
    }
    init{
        orientation=VERTICAL
        fun option(n:Int)=ctx.label(if(n==0)"实时播放 · 关闭缓冲" else "$n 秒",14,paper,true).tap{
            ctx.debugPrefs().edit().putInt(LOCAL_BUFFER,n).apply()
            choose(n)
        }
        choices[0]=put(option(0),F,42)
        for(group in (1..MAX_BUFFER_SECONDS).chunked(5)){
            gap(8)
            val line=put(ctx.row(),F,44)
            for(n in group){
                if(line.childCount>0)line.gap(6)
                choices[n]=line.put(option(n),0,44,1f)
            }
        }
        gap(14)
        put(hint,F,W)
        gap(10)
        put(ctx.label("仅对本地 SDR 视频生效。关闭设置后从当前位置重新缓冲。调节美颜时临时实时预览，完成后重新缓冲。预渲染期间暂停补帧、超分和调试图层。",12,dim)
            .apply{setSingleLine(false);gravity=Gravity.START;setLineSpacing(ctx.dp(3).toFloat(),1f)},F,W)
        choose(ctx.localBufferSeconds())
    }
}
