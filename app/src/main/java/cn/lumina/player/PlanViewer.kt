package cn.lumina.player

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.*
import android.widget.FrameLayout
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer

internal data class PlanClip(val source:VideoSource,val range:ClipPlan){
    val uri get()=source.uri
    companion object {
        // A grant is not a stable file identity. Recheck the source, and
        // for providers without random access verify the exact preview.
        fun open(ctx:Context,uri:Uri,origin:FrameOrigin):PlanClip? {
            val source=VideoSource.open(ctx,uri)
            val range=origin.previewRange(source.duration)?:return null
            if(source.id!=origin.source){
                val matches=ClipReader().use{reader->
                    reader.open(ctx,source)
                    val frame=reader.read(origin.ptsUs)?:return null
                    try{digest(RoleImport.preview(frame))==origin.digest}finally{frame.recycle()}
                }
                if(!matches)return null
            }
            return PlanClip(source,range)
        }
    }
}

// One decoder and one identification pass for both halves, including video.
// The private role keeps targets and pairs but has no saved plan overriding the draft.
internal class PlanViewer(ctx:Context,role:Role,private val error:(String)->Unit):FrameLayout(ctx){
    private val book=Catalog(listOf(role.copy(plans=RolePlans())),role.id)
    private var player:ExoPlayer?=null
    private var surface:Surface?=null
    private var still:Bitmap?=null
    private var draft=Controls(Look())
    private var pinned:Look?=null
    private var closed=false
    private val film=Film(ctx,{sink->
        surface=sink
        player?.setVideoSurface(sink)
    },error,{error("设备无法显示美颜预览")})
    private val caption=ctx.label("",12,paper).apply{background=ctx.shape(0xa0100f17.toInt(),12)}
    private var from=0L
    private var missing=false

    init{
        setBackgroundColor(android.graphics.Color.BLACK)
        film.setSecure(ctx.captureFlags()!=0)
        update()
        addView(film,F,F)
        addView(caption,LayoutParams(F,ctx.dp(25),Gravity.BOTTOM))
        film.setOnTouchListener(VideoGestures(film,{
            val (w,h)=film.sourceSize
            VideoSizePx(film.width,film.height,w,h)
        },{film.window},{film.window=it},{draft.compare},{
            player?.let{if(it.isPlaying)it.pause() else it.play()}
        },{film.window=VideoWindow()},{held->draft=draft.copy(original=held);update()}))
    }
    private val refresh=object:Runnable{
        override fun run(){
            if(closed)return
            val wait=android.os.SystemClock.uptimeMillis()-from
            caption.text=when{
                missing->"缺少预览图，请切换角度或补图"
                draft.original->"原画"
                film.count<=0 && wait<1600->"正在匹配角色…"
                film.count<=0->"暂未匹配 · 保留原画"
                player!=null->if(player?.isPlaying==true)"轻点暂停 · 长按原画" else "轻点播放 · 长按原画"
                draft.mode==Comparison.AXIS->"拖动分界线 · 长按原画"
                else->"长按看原画 · 双指缩放"
            }
            postDelayed(this,350)
        }
    }
    private fun update(){
        film.trial=PlanTrial(book,if(player==null)still else null,draft,pinned)
    }
    fun compare(plan:BeautyPlan,left:BeautyPlan?,split:Boolean){
        draft=Controls(plan.look,comparison=if(split)Comparison.AXIS else Comparison.OFF)
        pinned=left?.look
        update()
    }
    fun photo(bitmap:Bitmap?){
        releasePlayer()
        still=bitmap
        missing=bitmap==null
        film.visibility=if(missing)INVISIBLE else VISIBLE
        if(bitmap!=null)film.sourceSize=bitmap.width to bitmap.height
        film.window=VideoWindow()
        from=android.os.SystemClock.uptimeMillis()
        update()
    }
    private fun releasePlayer(){
        val p=player?:return
        player=null
        film.running=false
        p.release()
    }
    fun stopClip(){
        if(player!=null)photo(still)
    }
    fun play(clip:PlanClip,onError:()->Unit){
        releasePlayer()
        val p=ExoPlayer.Builder(context).build()
        player=p
        from=android.os.SystemClock.uptimeMillis()
        film.window=VideoWindow()
        film.sourceSize=0 to 0
        film.visibility=VISIBLE
        missing=false
        update()
        p.volume=0f
        p.repeatMode=Player.REPEAT_MODE_ONE
        p.addListener(object:Player.Listener{
            override fun onVideoSizeChanged(videoSize:VideoSize){
                if(player===p){
                    film.sourceSize=videoSize.width to videoSize.height
                    film.requestRender()
                }
            }
            override fun onIsPlayingChanged(isPlaying:Boolean){
                if(player===p){film.running=isPlaying;film.requestRender()}
            }
            override fun onPlayerError(error:PlaybackException){
                post{if(player===p && !closed){stopClip();onError()}}
            }
        })
        val range=clip.range
        p.setMediaItem(MediaItem.Builder().setUri(clip.uri).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(range.start)
                .setEndPositionMs(range.end).build()).build())
        surface?.let(p::setVideoSurface)
        p.prepare()
        p.playWhenReady=isShown
    }
    fun resume(){
        film.onResume()
        removeCallbacks(refresh);post(refresh)
    }
    fun pause(){
        removeCallbacks(refresh)
        player?.pause()
        film.onPause()
    }
    fun close(){
        closed=true
        removeCallbacks(refresh)
        releasePlayer()
        film.dispose()
    }
}
