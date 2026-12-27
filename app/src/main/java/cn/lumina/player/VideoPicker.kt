package cn.lumina.player

import android.app.Activity
import android.app.AlertDialog
import android.graphics.*
import android.view.*
import android.widget.*
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import kotlin.math.roundToInt

/** The player is only used for choosing a range. While sampling, show the
 * actual frames returned to the detector and release the playback decoder. */
internal class VideoPicker(private val ctx:Activity,private val source:VideoSource,initial:ClipPlan?,
    private val role:Role?,private val book:Catalog,private val worker:ExecutorService,
    private val cancel:()->Unit,private val review:(VideoDraft)->Unit):LinearLayout(ctx){
    private var plan=initial?:ClipPlan(0,source.duration)
    private var at=plan.start
    private var player:ExoPlayer?=null
    private var job:Future<*>?=null
    private var generation=0
    private val draft=VideoDraft(role?.photos.orEmpty())
    private var shortlist=listOf<RoleImport.Choice>()
    private val texture=TextureView(ctx)
    private val photo=ImageView(ctx)
    private val message=ctx.label("",13,paper)
    private val play=ctx.label("播放",14,accent,true)
    private val stamp=ctx.label("",13)
    private val seek=SeekBar(ctx).apply{max=100000}
    private val marks=object:View(ctx){
        private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=accent}
        override fun onDraw(canvas:Canvas){
            val span=width-seek.paddingLeft-seek.paddingRight
            for(item in draft.items.asSequence()+draft.pending.asSequence()){
                if(!plan.accepts(requireNotNull(item.candidate.ref.origin).ptsUs))continue
                val x=seek.paddingLeft+plan.tick(item.candidate.timeMs)*span/100000f
                canvas.drawCircle(x,height/2f,ctx.dp(3).toFloat(),pen)
            }
        }
    }
    private val start=ctx.label("",14,accent,true)
    private val end=ctx.label("",14,accent,true)
    private val detail=ctx.label("",13,dim).apply{isSingleLine=false}
    private val options=ctx.row(true)
    private val modes=ctx.row()
    private val reuse=CheckBox(ctx).apply{
        text="本机加密复用筛选数据 · 7 天"
        textSize=13f;setTextColor(paper);isChecked=source.reusable
    }
    private val results=ctx.row(true)
    private val counts=ctx.label("",13,dim).apply{isSingleLine=false}
    private val summary=ctx.label("",14,accent,true).apply{isSingleLine=false}
    private val strip=ctx.row()
    private val gallery=HorizontalScrollView(ctx).apply{addView(strip)}
    private val actions=ctx.row()
    private val scroll=ScrollView(ctx)
    private val gate=Object()
    private var paused=false
    private var deferred:ScanUpdate?=null
    private val running get()=job!=null

    init {
        orientation=VERTICAL
        setBackgroundColor(ink)
        setPadding(ctx.dp(14),0,ctx.dp(14),ctx.dp(12))
        val bar=put(ctx.row(),F,54)
        bar.put(ctx.symbol("back","取消选片").tap{requestExit()},44,44)
        bar.put(ctx.label("视频选片",19,paper,true));bar.gap()
        bar.put(ctx.label("全长  "+ClipTime.text(source.duration),13,dim))
        val body=ctx.row(true)
        scroll.addView(body,F,W)
        put(scroll,F,0,1f)
        val stage=body.put(FrameLayout(ctx).apply{setBackgroundColor(Color.BLACK)},F,194)
        stage.addView(texture,F,F)
        stage.addView(photo,F,F)
        stage.addView(message,FrameLayout.LayoutParams(F,ctx.dp(32),Gravity.BOTTOM))
        message.setBackgroundColor(0xb0100f17.toInt())
        texture.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->player?.let{fit(it.videoSize)}}
        val transport=body.put(ctx.row(),F,42)
        transport.put(play.tap(plum,14){toggle()},64,36)
        transport.gap(8)
        transport.put(stamp,0,38,1f)
        transport.put(ctx.label("全片",13,accent,true).tap{range(0,source.duration)},54,40)
        transport.put(ctx.label("附近 1 分钟",13,accent,true).tap{
            val left=(at-30000).coerceIn(0L,maxOf(0L,source.duration-60000))
            range(left,minOf(source.duration,left+60000))
        },90,40)
        body.put(marks,F,9)
        body.put(seek,F,34)
        seek.contentDescription="在所选时间段定位"
        seek.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onStartTrackingTouch(v:SeekBar){pausePlayback()}
            override fun onProgressChanged(v:SeekBar,i:Int,user:Boolean){
                if(user)go(plan.position(i))
            }
            override fun onStopTrackingTouch(v:SeekBar){}
        })
        body.put(results,F)
        results.put(summary,F)
        results.gap(6)
        results.put(gallery,F)
        results.put(counts,F)
        results.gap(8)
        body.put(options,F)
        val bounds=options.put(ctx.row(),F,46)
        bounds.put(start.tap(plum,14){edit(true)},0,44,1f);bounds.gap(8)
        bounds.put(end.tap(plum,14){edit(false)},0,44,1f)
        val quick=options.put(ctx.row(),F,44)
        quick.put(ctx.label("当前位置设为起点",13).tap{range(at,plan.end)},0,42,1f)
        quick.put(ctx.label("当前位置设为终点",13).tap{range(plan.start,at)},0,42,1f)
        options.gap(4)
        options.put(modes,F,42)
        options.gap(8)
        options.put(detail,F)
        if(source.reusable)options.put(reuse,W,42)
        options.put(ctx.label(if(source.reusable)"记录片段、人脸特征和筛选结果，不缓存图片。可在角色库清除。"
            else "该来源不支持跨次复用，本次仍会跳过重复帧。",12,dim).apply{isSingleLine=false},F)
        gap(8)
        put(actions,F,50)
        redraw()
        go(at)
        if(initial!=null)notifyUser("已恢复上次的片段与筛选精度")
    }
    private fun notifyUser(s:String)=Toast.makeText(ctx,s,Toast.LENGTH_SHORT).show()
    private fun fit(size:VideoSize){
        val w=texture.width.toFloat();val h=texture.height.toFloat()
        if(w*h==0f || size.width==0 || size.height==0)return
        val factor=size.width*size.pixelWidthHeightRatio/size.height*h/w
        texture.setTransform(Matrix().apply{setScale(minOf(1f,factor),minOf(1f,1f/factor),w/2,h/2)})
    }
    private fun video():ExoPlayer=player?:ExoPlayer.Builder(ctx).build().also{p->
        player=p
        p.volume=0f
        p.setVideoTextureView(texture)
        p.addListener(object:Player.Listener{
            override fun onVideoSizeChanged(videoSize:VideoSize){fit(videoSize)}
            override fun onPlayerError(error:PlaybackException){
                if(player===p){pausePlayback();caption("预览不可用，仍可输入时间尝试筛选")}
            }
        })
        p.setMediaItem(MediaItem.fromUri(source.uri))
        p.prepare()
    }
    private fun caption(text:String){
        message.text=text
        message.visibility=if(text.isEmpty())GONE else VISIBLE
    }
    private fun clock(ms:Long){
        at=ms.coerceIn(plan.start,plan.end)
        stamp.text=ClipTime.text(at,true)
        seek.progress=plan.tick(at)
    }
    private fun go(ms:Long){
        pausePlayback()
        clock(ms)
        photo.visibility=GONE
        texture.visibility=VISIBLE
        caption("")
        video().seekTo(minOf(at,plan.end-1))
    }
    private val follow=object:Runnable{
        override fun run(){
            val p=player?:return
            clock(p.currentPosition)
            if(at>=plan.end || p.playbackState==Player.STATE_ENDED){pausePlayback();return}
            postDelayed(this,120)
        }
    }
    private fun toggle(){
        if(player?.playWhenReady==true){pausePlayback();return}
        go(if(at>=plan.end)plan.start else at)
        video().play();play.text="暂停";post(follow)
    }
    private fun pausePlayback(){removeCallbacks(follow);player?.pause();play.text="播放"}
    private fun release(){
        pausePlayback();player?.release();player=null;texture.visibility=GONE
    }
    private fun range(a:Long,b:Long,depth:ScanDepth=plan.depth){
        if(a<0 || a>=b || b>source.duration)return notifyUser("起点需早于终点，且不能超出全长")
        val next=ClipPlan(a,b,depth)
        if(next==plan)return
        plan=next
        marks.invalidate()
        counts.text=""
        summary.text=if(draft.items.isEmpty())"" else "已保留 ${draft.items.size} 张 · 继续筛选可追加"
        redraw()
        go(at.coerceIn(a,b-1))
    }
    private fun edit(left:Boolean){
        pausePlayback()
        val box=EditText(ctx).apply{
            setSingleLine();setText(ClipTime.text(if(left)plan.start else plan.end,true));selectAll()
        }
        val frame=FrameLayout(ctx).apply{setPadding(ctx.dp(20),0,ctx.dp(20),0);addView(box)}
        val dialog=AlertDialog.Builder(ctx).setTitle(if(left)"筛选起点" else "筛选终点")
            .setMessage("输入时:分:秒、分:秒或秒数，可精确到毫秒。\n视频全长 "+ClipTime.text(source.duration,true))
            .setView(frame).setNegativeButton("取消",null).setPositiveButton("确定",null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val value=ClipTime.parse(box.text.toString())
            if(value==null || value>source.duration)box.error="请输入有效的视频时间"
            else if(if(left)value>=plan.end else value<=plan.start)box.error="起点需要早于终点"
            else{
                if(left)range(value,plan.end) else range(plan.start,value)
                go(if(left)value else value-1)
                dialog.dismiss()
            }
        }
    }
    private fun redraw(){
        start.text="起点  "+ClipTime.text(plan.start,true)
        end.text="终点  "+ClipTime.text(plan.end,true)
        modes.removeAllViews()
        for(d in ScanDepth.entries){
            if(modes.childCount>0)modes.gap(6)
            val on=d==plan.depth
            modes.put(ctx.label(d.title,14,if(on)accent else paper,on).tap(if(on)plum else tile,14,
                if(on)accent else 0){range(plan.start,plan.end,d)},0,40,1f)
        }
        val times=plan.times()
        val hint=if(times.size==1)"" else "  ·  每 ${plan.step/1000.0} 秒取一帧"
        detail.text="预计检查 ${times.size} 帧$hint\n"+if(plan.step>2000)"长片容易漏过短镜头，建议缩短片段或切换精筛。" else "拖动进度条定位，点起止时间可精确输入。"
        footer()
    }
    private fun footer(){
        actions.removeAllViews()
        fun action(name:String,primary:Boolean,run:()->Unit){
            if(actions.childCount>0)actions.gap(10)
            actions.put(ctx.label(name,15,if(primary)ink else paper,true)
                .tap(if(primary)accent else tile,22,action=run),0,48,1f)
        }
        options.visibility=if(running)GONE else VISIBLE
        results.visibility=if(running || summary.text.isNotEmpty())VISIBLE else GONE
        val transport=play.parent as ViewGroup
        seek.isEnabled=!running
        for(i in 0 until transport.childCount)transport.getChildAt(i).isEnabled=!running
        transport.alpha=if(running).55f else 1f
        if(running){
            action(if(paused)"继续筛选" else "暂停筛选",true){hold(!paused)}
            action("提前结束",false){finishScan("已停止")}
        }else{
            val size=draft.items.size
            action(if(size==0)"开始筛选" else "继续筛选",size==0){scan()}
            if(size>0)action("检查全部 $size 张",true){release();review(draft)}
        }
    }
    private fun hold(value:Boolean){
        synchronized(gate){paused=value;if(!value)gate.notifyAll()}
        if(!value){deferred?.let(::show);deferred=null}
        footer()
    }
    fun background(){
        pausePlayback()
        if(running)hold(true)
    }
    private fun stop(){
        generation++;job?.cancel(true);job=null;deferred=null
        synchronized(gate){paused=false;gate.notifyAll()}
    }
    fun requestExit(){
        val size=draft.items.size+draft.pending.size
        if(size==0)return cancel()
        pausePlayback()
        val resume=running && !paused
        if(resume)hold(true)
        AlertDialog.Builder(ctx).setTitle("退出选片？")
            .setMessage("本次累计的 $size 张候选尚未保存，退出后将清空。")
            .setNegativeButton("留下",null).setPositiveButton("退出"){_,_->cancel()}
            .setOnDismissListener{if(resume && running)hold(false)}.show()
    }
    fun close(){stop();release()}
    private fun display(bytes:ByteArray?,line:String){
        photo.visibility=VISIBLE
        photo.setImageBitmap(bytes?.let{BitmapFactory.decodeByteArray(it,0,it.size)})
        caption(line)
    }
    private fun inspect(choice:RoleImport.Choice){
        if(running)hold(true)
        release()
        val frame=choice.candidate
        // Looking at another segment must not move either boundary or clamp
        // that frame's timestamp to the active segment.
        val inside=plan.accepts(requireNotNull(frame.ref.origin).ptsUs)
        if(inside)clock(frame.timeMs)
        val title=if(inside)"入选" else "其他片段"
        display(choice.jpeg,"$title  ·  "+ClipTime.text(frame.timeMs,true)+"  ·  "+frame.ref.view.title)
    }
    private fun show(state:ScanUpdate){
        clock(state.at)
        val bytes=state.preview?:state.choices.firstOrNull()?.jpeg
        val tag=if(state.preview==null && bytes!=null)"候选预览  ·  "+ClipTime.text(state.choices.first().candidate.timeMs,true)
            else ClipTime.text(state.at,true)+"  ·  "+state.status
        display(bytes,tag)
        if(state.choices!==shortlist){
            shortlist=state.choices
            draft.preview(shortlist)
            renderPending()
        }
        summary.text="筛选 ${state.done} / ${state.total}  ·  暂增 ${draft.pending.size} 张  ·  已保留 ${draft.items.size} 张"
        counts.text="新分析 ${state.analyzed} 帧  ·  复用 ${state.reused} 帧\n"+
            "跳过重复 ${state.duplicates}  ·  淘汰 ${state.rejected}  ·  读取失败 ${state.unreadable}"+
            if(!state.historyOk)"\n无法保存筛选记录，本次仍可选片。" else ""
    }
    private fun renderPending(){
        marks.invalidate()
        // One card and one spacer per choice. Preserve the existing thumbnails
        // while the scanner updates only the current round.
        val keep=draft.items.size*2
        strip.removeViews(keep,strip.childCount-keep)
        for(item in draft.pending){
            val frame=item.candidate
            val card=strip.put(ctx.row(true).tap(tile,12){inspect(item)},104,110)
            val thumb=card.put(ImageView(ctx),62,62)
            thumb.setImageBitmap(BitmapFactory.decodeByteArray(item.avatar,0,item.avatar.size))
            thumb.background=ctx.shape(plum,12);thumb.clipToOutline=true
            card.put(ctx.label(ClipTime.text(frame.timeMs,true),12,paper,true),F,20)
            card.put(ctx.label(frame.ref.view.title+" · "+(frame.quality*100).roundToInt()+" 分",12,dim),F,18)
            strip.gap(6)
        }
        if(draft.pending.isNotEmpty()){
            val offset=ctx.dp(110*draft.items.size)
            gallery.post{gallery.scrollTo(offset,0)}
        }
    }
    private fun finishScan(reason:String){
        stop()
        val first=draft.pending.firstOrNull()
        val added=draft.finish()
        summary.text=reason+if(draft.items.isEmpty())" · 暂无新候选，可调整时段或精度"
            else " · 新增 $added 张 · 累计 ${draft.items.size} 张"
        footer()
        first?.let(::inspect)
    }
    private fun scan(){
        release()
        val token=++generation
        val scope=plan
        val history=if(reuse.isChecked)ScanHistory(ctx.noBackupFilesDir,source.id) else null
        shortlist=emptyList()
        summary.text=if(draft.items.isEmpty())"正在读取视频轨道…" else "正在读取视频轨道 · 已保留 ${draft.items.size} 张"
        counts.text=""
        display(null,"准备筛选");clock(plan.start);scroll.scrollTo(0,0)
        job=worker.submit{
            try{
                RoleImport.video(ctx.applicationContext,source,scope,role,book,history){update->
                    synchronized(gate){while(paused)gate.wait()}
                    ctx.runOnUiThread{
                        if(token==generation){
                            if(paused)deferred=update else show(update)
                        }
                    }
                }
                ctx.runOnUiThread{
                    if(token==generation){
                        deferred?.let(::show)
                        finishScan("已完成")
                    }
                }
            }catch(_:InterruptedException){ /* User cancelled the scan. */ }
            catch(e:Exception){
                ctx.runOnUiThread{if(token==generation)finishScan((e as? PhotoProblem)?.message?:"读取失败，请换用本地视频")}
            }
        }
        footer()
    }
}
