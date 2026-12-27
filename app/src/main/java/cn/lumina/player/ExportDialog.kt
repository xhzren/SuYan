package cn.lumina.player

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import java.io.File
import java.io.FileInputStream
import kotlin.math.*

internal class ExportDialog(private val host:Activity,private val source:Uri,
                           private val name:String,private val lookName:String,
                           private val controls:Controls,private val framing:VideoWindow,
                           private val effects:Boolean,private val done:()->Unit){
    companion object {const val SAVE=191}
    private val main=Handler(Looper.getMainLooper())
    private val ctx=host.applicationContext
    private val book=RoleStore.book
    private val flags=ctx.enhancements()
    private val canStyle=effects && controls.amount>0 && book!=null
    private var choice=if(canStyle)ExportMode.current(controls) else ExportMode.ORIGINAL
    private var dialog:Dialog?=null
    private var worker:Thread?=null
    private var temporary:File?=null
    private var picking=false
    @Volatile private var closed=false

    private fun showPanel(content:View,cancel:()->Unit){
        dialog?.dismiss()
        dialog=Dialog(host,android.R.style.Theme_Material_Dialog_NoActionBar).apply{
            setContentView(ScrollView(host).apply{
                background=host.shape(ink,24,0x30ffffff)
                addView(content,FrameLayout.LayoutParams(F,W))
            })
            setOnCancelListener{cancel()}
            setCanceledOnTouchOutside(false)
            window?.apply{
                setBackgroundDrawableResource(android.R.color.transparent)
                setDimAmount(.62f)
                addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            show()
        }
        resize()
    }
    fun resize(){
        val size=host.resources.configuration
        dialog?.window?.setLayout(host.dp(min(388,max(1,size.screenWidthDp-28))),W)
    }

    fun show()=with(host){
        val panel=row(true).apply{setPadding(dp(20),dp(20),dp(20),dp(16))}
        panel.put(label("导出视频",20,paper,true).apply{gravity=Gravity.START or Gravity.CENTER_VERTICAL},F,32)
        val note=when{
            !effects->"兼容播放仅支持保存原片"
            book==null->"角色库暂不可用，仅支持保存原片"
            controls.amount==0->"美颜强度为零，可返回调高强度"
            else->listOfNotNull(book.current?.name,book.current?.plans?.active?.style?.title?:lookName,
                "${controls.amount}%").joinToString("  ·  ")
        }
        panel.put(label(note,13,dim).apply{gravity=Gravity.START or Gravity.CENTER_VERTICAL},F,30)
        panel.gap(8)
        val buttons=mutableMapOf<ExportMode,LinearLayout>()
        val hint=label("",12,dim).apply{isSingleLine=false;maxLines=3;gravity=Gravity.START or Gravity.CENTER_VERTICAL}
        val next=label("",15,ink,true)
        fun refresh(){
            for((mode,button) in buttons){
                val active=choice==mode
                button.isSelected=active
                button.background=shape(if(active)plum else tile,14,if(active)accent else 0)
                (button.getChildAt(2) as TextView).text=if(active)"✓" else ""
            }
            hint.text=if(choice==ExportMode.ORIGINAL)"复制原文件，保留原有格式、画面和声音。"
                else "整段原速导出为 MP4，保留声音。不会录入播放控件、缩放、补帧和调试信息。"
            next.text=if(choice==ExportMode.ORIGINAL)"选择保存位置" else "开始导出"
        }
        for(mode in ExportMode.entries){
            if(!canStyle && mode!=ExportMode.ORIGINAL)continue
            val description=when(mode){
                ExportMode.BEAUTY->"仅保留美颜后的完整画面"
                ExportMode.DUAL->"竖版左右排，横版上下排"
                ExportMode.AXIS->"左侧 ${(framing.split*100).roundToInt()}% 原片，右侧美颜"
                ExportMode.ORIGINAL->"不应用美颜和对比"
            }
            val button=panel.put(row(),F,62)
            buttons[mode]=button
            val icon=when(mode){
                ExportMode.DUAL->"dual";ExportMode.AXIS->"split"
                ExportMode.BEAUTY->"beauty";ExportMode.ORIGINAL->"export"
            }
            button.put(symbol(icon,mode.title,accent,20),44,40)
            val text=button.put(row(true),0,F,1f)
            text.put(label(mode.title,15,paper,true).apply{gravity=Gravity.CENTER_VERTICAL},F,24)
            text.put(label(description,12,dim).apply{gravity=Gravity.CENTER_VERTICAL},F,21)
            button.put(label("",18,accent,true),34,40)
            button.contentDescription="${mode.title}，$description"
            button.setOnClickListener{choice=mode;refresh()}
            panel.gap(7)
        }
        panel.put(hint,F,W).apply{setPadding(0,dp(6),0,dp(12))}
        val actions=panel.put(row(),F,46)
        actions.put(label("取消",15).tap(tile){close()},0,44,1f)
        actions.gap(10)
        actions.put(next.tap(accent){start()},0,44,2f)
        refresh()
        showPanel(panel,::close)
    }

    private fun start(){
        if(choice==ExportMode.ORIGINAL){chooseDestination();return}
        val plan=ExportPlan(choice,controls,framing.split,flags,requireNotNull(book))
        run("正在导出 · ${choice.title}",{
            val file=ExportCache.create(ctx,".mp4")
            try{
                VideoExport(ctx,source,plan).render(file,it)
                file
            }catch(e:Throwable){file.delete();throw e}
        }){temporary=it;chooseDestination()}
    }

    private fun chooseDestination(){
        val original=choice==ExportMode.ORIGINAL
        val mime=if(original)runCatching{ctx.contentResolver.getType(source)}.getOrNull()?:"video/*" else "video/mp4"
        val stem=name.substringBeforeLast('.').take(80).replace('/','_')
        val suffix=if(original)name.substringAfterLast('.', "mp4").take(10) else "mp4"
        val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
            type=mime
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_TITLE,"${stem}_${choice.title}.$suffix")
        }
        dialog?.dismiss();dialog=null
        picking=true
        try{host.startActivityForResult(intent,SAVE)}
        catch(_:Exception){finish("无法打开系统文件选择器")}
    }

    fun destination(uri:Uri?){
        if(!picking || closed)return
        picking=false
        if(uri==null){close();return}
        if(uri==source || uri.scheme!="content"){finish("请选择新的文件位置");return}
        val file=temporary
        run("正在保存",{update->
            val resolver=ctx.contentResolver
            val length=file?.length()?:runCatching{
                resolver.openAssetFileDescriptor(source,"r")?.use{it.length}
            }.getOrNull()?:-1L
            val input=if(file!=null)FileInputStream(file)
                else requireNotNull(resolver.openInputStream(source))
            input.use{
                val descriptor=requireNotNull(resolver.openFileDescriptor(uri,"rw"))
                if(descriptor.statSize>0){
                    descriptor.close()
                    throw ExportProblem("目标文件已有内容，请另存为新文件")
                }
                try{
                    ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use{out->
                        copyExport(input,out,length,update)
                    }
                }catch(e:Throwable){
                    runCatching{DocumentsContract.deleteDocument(resolver,uri)}
                    throw e
                }
            }
            null
        }){finish("视频已保存")}
    }

    private fun run(title:String,task:((Int)->Unit)->File?,success:(File?)->Unit){
        val panel=host.row(true).apply{setPadding(host.dp(20),host.dp(20),host.dp(20),host.dp(18))}
        val label=panel.put(host.label(title,17,paper,true),F,36)
        val bar=panel.put(ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal).apply{
            isIndeterminate=true
            progressTintList=ColorStateList.valueOf(accent)
            indeterminateTintList=ColorStateList.valueOf(accent)
        },F,32)
        panel.put(host.label("请保持映柔在前台",13,dim),F,30)
        panel.gap(14)
        panel.put(host.label("取消",15).tap(tile){close()},F,44)
        showPanel(panel,::close)
        worker=Thread({
            try{
                val result=task{p->main.post{
                    if(!closed){
                        bar.isIndeterminate=false;bar.progress=p
                        label.text="$title · $p%"
                    }
                }}
                main.post{
                    worker=null
                    if(closed)result?.delete() else success(result)
                }
            }catch(e:Throwable){
                if(!closed){
                    Log.w("Lumina","Export failed",e)
                    main.post{if(!closed)finish(when(e){
                        is ExportProblem->e.message
                        is java.io.IOException->"文件读写失败，请检查可用空间和文件权限"
                        is SecurityException->"没有文件访问权限，请重新选择"
                        else->"导出失败，请检查视频格式、设备编码能力和可用空间"
                    })}
                }
            }
        },"MovieExport").apply{start()}
    }
    private fun finish(message:String?){
        Toast.makeText(ctx,message,Toast.LENGTH_LONG).show()
        close()
    }
    fun close(){
        if(closed)return
        closed=true
        worker?.interrupt()
        temporary?.delete()
        dialog?.dismiss();dialog=null
        done()
    }
}
