package cn.lumina.player

import android.app.Activity
import android.app.AlertDialog
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

// Reused by the settings panel when returning from the encoded preview.
internal class ExportSettings(private val host:Activity,private val duration:Long,private val position:Long) {
    var options=ExportOptions()
        private set
    val timed=duration in 1..Long.MAX_VALUE/1000
    private var editor:AlertDialog?=null
    private val hasHevc by lazy {
        val mime=ExportCodec.HEVC.mime
        runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info->
                info.isEncoder && mime in info.supportedTypes && runCatching {
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in
                        info.getCapabilitiesForType(mime).colorFormats
                }.getOrDefault(false)
            }
        }.getOrDefault(false)
    }
    fun close(){editor?.dismiss();editor=null}

    fun previewRange():ExportRange {
        return options.range?.preview()?:ExportRange.around(position,duration,5000)
    }

    fun panel(changed:()->Unit):LinearLayout=with(host){
        val panel=row(true)
        fun heading(text:String)=panel.put(label(text,13,dim,true).apply{
            gravity=Gravity.START or Gravity.CENTER_VERTICAL
        },F,32)
        fun <T> choices(values:List<T>,initial:T,title:(T)->String,choose:(T)->Unit){
            val group=panel.put(row(),F,40)
            val cells=mutableListOf<TextView>()
            fun mark(active:T){
                cells.forEachIndexed{i,v->
                    val on=values[i]==active
                    v.isSelected=on
                    v.setTextColor(if(on)accent else paper)
                    v.background=shape(if(on)plum else tile,12,if(on)accent else 0)
                }
            }
            for(value in values){
                if(cells.isNotEmpty())group.gap(6)
                cells+=group.put(label(title(value),14).apply{
                    setOnClickListener{choose(value);mark(value);changed()}
                },0,F,1f)
            }
            mark(initial)
        }
        if(timed){
            val heading=heading("")
            val times=panel.put(row(),F,44)
            val start=times.put(label("",14,accent,true),0,F,1f)
            times.put(label("至",12,dim),28,F)
            val end=times.put(label("",14,accent,true),0,F,1f)
            val quick=panel.put(row(),F,40)
            val shortcuts=listOf(0,10,30,60)
            fun redraw(){
                val selected=options.range
                heading.text="导出范围  ·  共 "+ClipTime.text(selected?.length?:duration,true)
                start.text=ClipTime.text(selected?.start?:0L,true)
                end.text=ClipTime.text(selected?.end?:duration,true)
                start.contentDescription="起点 "+start.text
                end.contentDescription="终点 "+end.text
                for(i in shortcuts.indices){
                    val v=quick.getChildAt(i*2) as TextView
                    val on=if(i==0)selected==null else selected!=null &&
                        selected.length==shortcuts[i]*1000L && selected==ExportRange.around(position,duration,selected.length)
                    v.setTextColor(if(on)accent else dim)
                    v.isSelected=on
                }
            }
            fun select(range:ExportRange?){
                options=options.copy(range=range?.takeIf{it.length<duration})
                redraw()
                changed()
            }
            start.tap(plum,12){edit(true,::select)}
            end.tap(plum,12){edit(false,::select)}
            for(seconds in shortcuts){
                if(seconds>0)quick.gap(3)
                val text=if(seconds==0)"全片" else "附近${seconds}秒"
                quick.put(label(text,12).tap{
                    select(if(seconds==0)null else ExportRange.around(position,duration,seconds*1000L))
                },0,F,1f)
            }
            redraw()
        }else heading("暂未读取到时长，仅可导出全片")
        heading("分辨率上限")
        choices(ExportSize.entries,options.size,{it.label}){options=options.copy(size=it)}
        heading("画质")
        choices(ExportQuality.entries,options.quality,{it.label}){options=options.copy(quality=it)}
        if(hasHevc){
            heading("编码格式")
            choices(ExportCodec.entries,options.codec,{it.label}){options=options.copy(codec=it)}
        }else heading("编码格式  ·  H.264")
        panel
    }

    private fun edit(left:Boolean,select:(ExportRange)->Unit){
        val a=options.range?.start?:0L
        val b=options.range?.end?:duration
        val box=EditText(host).apply{
            setSingleLine()
            setText(ClipTime.text(if(left)a else b,true))
            selectAll()
        }
        val frame=FrameLayout(host).apply{setPadding(host.dp(20),0,host.dp(20),0);addView(box)}
        val dialog=AlertDialog.Builder(host).setTitle(if(left)"导出起点" else "导出终点")
            .setMessage("输入时:分:秒、分:秒或秒数，可精确到毫秒。\n视频全长 "+ClipTime.text(duration,true))
            .setView(frame).setNegativeButton("取消",null).setPositiveButton("确定",null)
            .setNeutralButton("用播放位置",null).show()
        editor=dialog
        dialog.setOnDismissListener{editor=null}
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener{
            box.setText(ClipTime.text(position.coerceIn(0L,duration),true))
            box.selectAll()
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val range=if(left)ExportRange.parse(box.text.toString(),ClipTime.text(b,true),duration)
                else ExportRange.parse(ClipTime.text(a,true),box.text.toString(),duration)
            if(range==null)box.error="请检查时间格式、起止顺序和视频全长"
            else{select(range);dialog.dismiss()}
        }
    }
}
