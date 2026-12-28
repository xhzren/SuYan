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
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.io.FileInputStream
import kotlin.math.*

internal class ExportDialog(private val host:Activity,private val source:Uri,
                           private val name:String,private val lookName:String,
                           private val controls:Controls,private val framing:VideoWindow,
                           private val effects:Boolean,private val duration:Long,position:Long,
                           private val video:Format?,private val audio:Format?,
                           private val beforeRender:()->(()->Unit)?,private val done:()->Unit){
    companion object {const val SAVE=191}
    private val main=Handler(Looper.getMainLooper())
    private val ctx=host.applicationContext
    private val book=RoleStore.book
    private val flags=ctx.enhancements()
    private val canStyle=effects && controls.amount>0 && book!=null
    private var choice=if(canStyle)ExportMode.current(controls) else ExportMode.ORIGINAL
    private val settings=ExportSettings(host,duration,position)
    private var movie:ExoPlayer?=null
    private var foreground=true
    private var playPreview=true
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
        val buttons=mutableMapOf<ExportMode,TextView>()
        val hint=label("",12,dim).apply{isSingleLine=false;gravity=Gravity.START or Gravity.CENTER_VERTICAL}
        val next=label("",15,ink,true)
        val preview=label("试看片段",14,accent,true)
        val fields=row(true)
        fun refresh(){
            for((mode,button) in buttons){
                val active=choice==mode
                button.isSelected=active
                button.setTextColor(if(active)accent else paper)
                button.background=shape(if(active)plum else tile,12,if(active)accent else 0)
            }
            val copy=choice==ExportMode.ORIGINAL
            fields.visibility=if(copy)View.GONE else View.VISIBLE
            preview.visibility=if(copy || !settings.timed)View.GONE else View.VISIBLE
            next.text=if(copy)"选择保存位置" else "开始导出"
            hint.text=if(copy)"复制完整原文件，保留所有轨道，不裁剪。" else estimate()
        }
        for(pair in ExportMode.entries.filter{canStyle || it==ExportMode.ORIGINAL}.chunked(2)){
            val line=panel.put(row(),F,42)
            for(mode in pair){
                if(line.childCount>0)line.gap(6)
                val title=when(mode){
                    ExportMode.ORIGINAL->"复制原片"
                    ExportMode.AXIS->"水平轴 · ${(framing.split*100).roundToInt()}%"
                    else->mode.title
                }
                buttons[mode]=line.put(label(title,14).apply{
                    setOnClickListener{choice=mode;refresh()}
                },0,F,1f)
            }
            panel.gap(6)
        }
        panel.put(fields,F,W)
        if(canStyle)fields.put(settings.panel(::refresh),F,W)
        panel.put(hint,F,W).apply{setPadding(0,dp(10),0,dp(12))}
        val actions=panel.put(row(),F,46)
        actions.put(label("取消",14,dim).tap{close()},52,44)
        actions.put(preview.tap(plum,14){start(true)},0,44,1f)
        actions.gap(6)
        actions.put(next.tap(accent,14){start(false)},0,44,1.25f)
        refresh()
        showPanel(panel,::close)
    }

    private fun plan(options:ExportOptions)=ExportPlan(choice,controls,framing.split,flags,requireNotNull(book),options)

    private fun estimate():String{
        val o=settings.options
        val durationMs=o.range?.length?:duration
        val details=if(video!=null && video.width>0 && video.height>0 && durationMs>0){
            val rotation=video.rotationDegrees.takeIf{it in listOf(0,90,180,270)}?:0
            val size=plan(o).layout(video.width,video.height,rotation,2,2){_,_->true}
            val rate=video.frameRate.takeIf{it.isFinite() && it>=1f}?.roundToInt()?:30
            val bytes=o.estimatedBytes(o.bitrate(size.w,size.h,rate),durationMs,
                audio?.let{it.averageBitrate.takeIf{b->b>0}?:160000}?:0)
            "预计 ${size.w} × ${size.h}  ·  约 ${fileAmount(bytes)}\n"
        }else ""
        val trial=if(settings.timed)"试看从 ${ClipTime.text(settings.previewRange().start,true)} 开始，最多 5 秒。" else ""
        return details+trial+"实际尺寸依设备而定，请预留两份成片空间。"
    }

    private fun start(trial:Boolean){
        if(choice==ExportMode.ORIGINAL){chooseDestination();return}
        val options=settings.options
        val range=if(trial)settings.previewRange() else options.range
        val plan=plan(options.copy(range=range))
        val awaitBuffer=beforeRender()
        var latest:ExportStats?=null
        run(if(trial)"生成试看片段" else "正在导出 · ${choice.title}",{update->
            awaitBuffer?.invoke()
            checkExport()
            val file=ExportCache.create(ctx,".mp4")
            try{
                VideoExport(ctx,source,plan).render(file){stats->
                    latest=stats
                    val remaining=stats.remainingMs?.let{"  ·  约剩 "+ClipTime.text(it)}?:""
                    update(stats.percent,stats.format()+"\n"+stats.speed()+remaining)
                }
                file
            }catch(e:Throwable){file.delete();throw e}
        }){result->
            temporary=requireNotNull(result)
            if(trial)preview(result,requireNotNull(range),requireNotNull(latest)) else chooseDestination()
        }
    }

    fun foreground(active:Boolean){
        foreground=active
        movie?.playWhenReady=active && playPreview
    }

    private fun clearPreview(){
        movie?.release()
        movie=null
        temporary?.delete()
        temporary=null
    }

    private fun preview(file:File,range:ExportRange,stats:ExportStats)=with(host){
        val panel=row(true).apply{setPadding(dp(16),dp(14),dp(16),dp(16))}
        panel.put(label("成片试看  ·  "+choice.title,17,paper,true),F,34)
        panel.put(label(ClipTime.text(range.start,true)+"  –  "+ClipTime.text(range.end,true),13,dim),F,28)
        val stage=panel.put(FrameLayout(host).apply{setBackgroundColor(android.graphics.Color.BLACK)},
            F,(resources.configuration.screenHeightDp-265).coerceIn(140,370))
        val screen=TextureView(host)
        stage.addView(screen,FrameLayout.LayoutParams(F,F,Gravity.CENTER))
        stage.addOnLayoutChangeListener{_,l,t,r,b,_,_,_,_->
            val scale=min((r-l).toDouble()/stats.size.w,(b-t).toDouble()/stats.size.h)
            if(scale>0){
                val w=max(1,(stats.size.w*scale).roundToInt())
                val h=max(1,(stats.size.h*scale).roundToInt())
                if(screen.layoutParams.width!=w || screen.layoutParams.height!=h)
                    screen.layoutParams=FrameLayout.LayoutParams(w,h,Gravity.CENTER)
            }
        }
        val player=ExoPlayer.Builder(host).build()
        movie=player
        playPreview=true
        player.setAudioAttributes(AudioAttributes.DEFAULT,true)
        player.repeatMode=Player.REPEAT_MODE_ONE
        player.setVideoTextureView(screen)
        player.addListener(object:Player.Listener{
            override fun onPlayerError(error:PlaybackException){
                if(movie===player)Toast.makeText(ctx,"无法播放试看片段，请更换编码或降低分辨率",Toast.LENGTH_LONG).show()
            }
        })
        stage.setOnClickListener{
            playPreview=!player.playWhenReady
            player.playWhenReady=playPreview && foreground
        }
        panel.put(label(stats.format(),13,dim),F,26)
        panel.put(label(fileAmount(file.length())+"  ·  "+stats.speed()+"  ·  点击画面暂停",12,dim),F,26)
        panel.gap(6)
        fun back(){clearPreview();show()}
        val actions=panel.put(row(),F,44)
        actions.put(label("返回调整",14).tap(tile){back()},0,F,1f)
        actions.gap(8)
        actions.put(label(if(settings.options.range==null)"导出全片" else "导出所选片段",14,ink,true).tap(accent){
            val sameRange=settings.options.range==range
            if(sameRange){
                // This short preview is already the exact requested file.
                movie?.release()
                movie=null
                chooseDestination()
            }else{
                clearPreview()
                start(false)
            }
        },0,F,1.35f)
        showPanel(panel,::back)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.prepare()
        player.playWhenReady=foreground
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
                        copyExport(input,out,length){update(it,null)}
                    }
                }catch(e:Throwable){
                    runCatching{DocumentsContract.deleteDocument(resolver,uri)}
                    throw e
                }
            }
            null
        }){finish("视频已保存")}
    }

    private fun run(title:String,task:((Int,String?)->Unit)->File?,success:(File?)->Unit){
        val panel=host.row(true).apply{setPadding(host.dp(20),host.dp(20),host.dp(20),host.dp(18))}
        val label=panel.put(host.label(title,17,paper,true),F,36)
        val bar=panel.put(ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal).apply{
            isIndeterminate=true
            progressTintList=ColorStateList.valueOf(accent)
            indeterminateTintList=ColorStateList.valueOf(accent)
        },F,32)
        val stats=panel.put(host.label("",13,accent).apply{isSingleLine=false;visibility=View.GONE},F,46)
        panel.put(host.label("请保持映柔在前台",13,dim),F,30)
        panel.gap(14)
        panel.put(host.label("取消",15).tap(tile){close()},F,44)
        showPanel(panel,::close)
        worker=Thread({
            try{
                val result=task{p,detail->main.post{
                    if(!closed){
                        if(p>=0){
                            bar.isIndeterminate=false;bar.progress=p
                            label.text="$title · $p%"
                        }
                        if(detail!=null){stats.visibility=View.VISIBLE;stats.text=detail}
                    }
                }}
                main.post{
                    if(closed)result?.delete() else{
                        worker=null
                        success(result)
                    }
                }
            }catch(e:Throwable){
                if(!closed){
                    Log.w("Lumina","Export failed",e)
                    main.post{
                        if(closed)return@post
                        worker=null
                        val message=when(e){
                            is ExportProblem->e.message
                            is java.io.IOException->"文件读写失败，请检查可用空间和文件权限"
                            is SecurityException->"没有文件访问权限，请重新选择"
                            else->"导出失败，请检查视频格式、设备编码能力和可用空间"
                        }
                        if(temporary!=null || choice==ExportMode.ORIGINAL)finish(message)
                        else{
                            Toast.makeText(ctx,message,Toast.LENGTH_LONG).show()
                            show()
                        }
                    }
                }
            }finally{
                val thread=Thread.currentThread()
                main.post{
                    if(closed && worker===thread){
                        worker=null
                        done()
                    }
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
        settings.close()
        clearPreview()
        dialog?.dismiss();dialog=null
        // On cancellation let the worker release its codecs first.
        if(worker==null)done()
    }
}
