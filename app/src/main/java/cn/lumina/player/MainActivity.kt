package cn.lumina.player

import android.app.*
import android.os.*
import android.content.*
import android.content.res.Configuration
import android.net.Uri
import android.provider.OpenableColumns
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import android.text.InputType
import android.database.Cursor
import android.util.Log
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import java.util.Locale
import kotlin.math.*

@Suppress("DEPRECATION")
class MainActivity: Activity() {
    private val prefs by lazy { getSharedPreferences("looks", MODE_PRIVATE) }
    private val ui=Handler(Looper.getMainLooper())
    private lateinit var root:FrameLayout
    private var player:ExoPlayer?=null
    private var film:Film?=null
    private var local:LocalBuffer?=null
    private var plain:SurfaceView?=null
    private var uri:Uri?=null
    private var titleText=""
    private var portraitMode=true
    private var settings=Controls(Look())
    private var preset=Look.defaultName
    private val overlayLaunch=OverlayLaunch(this)
    private var section=AppPage.PLAY
    private var address:EditText?=null
    private val roleTab=78
    private val sharingChanged:()->Unit={if(player==null && section==AppPage.OVERLAY)home()}
    private val page=BeautyPage()
    private val makeupLevels by lazy { MakeupLevels(prefs.all) }
    private var framing=VideoWindow()
    private lateinit var touch:FrameLayout
    private lateinit var restore:View
    private var editor=false
    private var visible=true
    private var scrubbing=false
    private var waitingSurface=false
    private var resumed=false
    private var resumePlay=false
    private var pinned=false
    private var warning:AlertDialog?=null
    private var enrollment:Dialog?=null
    private var exporting:ExportDialog?=null
    private var movieSize=Pair(0,0)
    private var bars=mutableListOf<View>()
    private val hide=Runnable{if(!editor && !scrubbing && player?.isPlaying==true)show(false)}
    private var sync:(()->Unit)?=null
    private val tick=object:Runnable{
        override fun run(){if(player!=null){if(visible)sync?.invoke();ui.postDelayed(this,350)}}
    }

    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        root=FrameLayout(this).apply{setBackgroundColor(ink);isMotionEventSplittingEnabled=false}
        setContentView(root)
        if(Build.VERSION.SDK_INT>=30)window.setDecorFitsSystemWindows(false)
        else window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        root.setOnApplyWindowInsetsListener { view,insets ->
            if(Build.VERSION.SDK_INT>=30){
                val a=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val keyboard=if(section==AppPage.NETWORK)insets.getInsets(WindowInsets.Type.ime()).bottom else 0
                view.setPadding(a.left,a.top,a.right,max(a.bottom,keyboard))
            }else view.setPadding(insets.systemWindowInsetLeft,insets.systemWindowInsetTop,insets.systemWindowInsetRight,insets.systemWindowInsetBottom)
            insets
        }
        root.requestApplyInsets()
        section=AppPage.entries.find{it!=AppPage.ROLES && it.name==state?.getString("section")}?:AppPage.PLAY
        overlayLaunch.mode=Sharing.entries.find{it.name==state?.getString("sharingMode")}?:Sharing.SCREEN_REGION
        portraitMode=resources.configuration.orientation!=Configuration.ORIENTATION_LANDSCAPE
        val (name,look)=Look.restore(prefs.all)
        preset=name
        settings=Controls(look,prefs.getBoolean("on",true),
            amount=prefs.getInt("amount",100).coerceIn(0,100))
        if(prefs.contains("preset") && prefs.getInt("lookVersion",0)<6)remember()
        val requested=state?.getString("current")?.let(Uri::parse)?:external(intent)
        if(requested!=null && valid(requested))open(requested,state?.getLong("time")?:0,state?.getBoolean("play")?:true)
        else home()
    }
    private fun external(intent:Intent?):Uri?=when(intent?.action){
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
            ?:intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.let(Uri::parse)
        else -> null
    }
    private fun valid(u:Uri)=when(u.scheme){
        "content" -> !u.authority.isNullOrBlank()
        "http","https" -> !u.host.isNullOrBlank() && u.userInfo==null && !u.toString().any {it.isWhitespace()}
        else -> false
    }
    override fun onSaveInstanceState(out:Bundle){
        super.onSaveInstanceState(out)
        out.putString("section",section.name)
        out.putString("sharingMode",overlayLaunch.mode.name)
        out.putString("current",uri?.toString())
        out.putLong("time",player?.currentPosition?:0);out.putBoolean("play",player?.playWhenReady==true)
    }
    override fun onConfigurationChanged(new:Configuration){
        super.onConfigurationChanged(new)
        portraitMode=new.orientation!=Configuration.ORIENTATION_LANDSCAPE
        if(player==null)home() else controls()
        sizeSettings()
        exporting?.resize()
    }
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    private fun remember()=prefs.saveLook(preset,settings,makeupLevels)
    private fun adjust(c:Controls){
        // A pan at base zoom only applies to the filled pair. Keep it
        // during a temporary long press, clear it when switching modes.
        if(settings.comparison!=c.comparison && !framing.enlarged && framing.canReset)
            updateWindow(framing.reset())
        settings=c;film?.configure(c);sync?.invoke()
    }
    private fun add(v:View,w:Int=F,h:Int=F,align:Int=Gravity.CENTER,margin:Int=0){
        root.addView(v,FrameLayout.LayoutParams(dp(w),dp(h),align).apply{setMargins(dp(margin),0,dp(margin),0)})
    }
    private var debugDialog:Dialog?=null
    private fun debugSettings(){
        if(debugDialog!=null)return
        val dialog=Dialog(this,android.R.style.Theme_Material_Dialog_NoActionBar)
        debugDialog=dialog
        dialog.setContentView(DebugPanel(this){dialog.dismiss()})
        val before=localBufferSeconds()
        dialog.setOnDismissListener{
            debugDialog=null
            if(!isFinishing && !isDestroyed && before!=localBufferSeconds())checkBuffer()
            schedule()
        }
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply{
            setBackgroundDrawableResource(android.R.color.transparent)
            setDimAmount(if(player==null).6f else .10f)
        }
        dialog.show()
        sizeSettings()
    }
    private fun sizeSettings(){
        val window=debugDialog?.window?:return
        val home=player==null
        val width=dp(resources.configuration.screenWidthDp)
        val height=dp(resources.configuration.screenHeightDp)
        window.setGravity(when{home->Gravity.CENTER;portraitMode->Gravity.BOTTOM;else->Gravity.END})
        window.setLayout(min(width,dp(if(home)540 else 400)),
            if(home || !portraitMode)F else min(dp(510),(height*.54f).toInt()))
    }
    private fun roles()=startActivity(Intent(this,RoleActivity::class.java))
    private val roleChanged:()->Unit={
        if(player==null){if(section==AppPage.PLAY)home()}else if(!checkBuffer())controls()
    }
    override fun onStart(){
        super.onStart()
        RoleStore.watch(this,roleChanged)
        OverlayService.observers.add(sharingChanged)
        if(player==null){
            if(section==AppPage.PLAY || section==AppPage.OVERLAY || section==AppPage.SETTINGS)home()
        }else if(!checkBuffer())sync?.invoke()
    }
    override fun onStop(){
        OverlayService.observers.remove(sharingChanged)
        RoleStore.unwatch(roleChanged)
        super.onStop()
    }
    private fun navigate(next:AppPage){
        if(next==AppPage.ROLES){
            startActivityForResult(Intent(this,RoleActivity::class.java).putExtra(AppPage.ROLE_TAB,true),roleTab)
            overridePendingTransition(0,0)
            return
        }
        if(section==AppPage.NETWORK)closeAddress()
        section=next
        home()
    }
    private fun closeAddress(){
        address?.let{getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(it.windowToken,0)}
        address=null
    }
    private fun home(){
        root.removeAllViews();root.setBackgroundColor(ink)
        val stack=root.pageShell(section,section==AppPage.PLAY && !portraitMode,::navigate)
        when(section){
            AppPage.PLAY->landing(stack)
            AppPage.NETWORK->link(stack)
            AppPage.OVERLAY->overlayLaunch.page(stack)
            AppPage.SETTINGS->stack.settingsPage(::navigate)
            AppPage.BUFFER,AppPage.CAPTURE,AppPage.DEBUG->
                stack.put(DebugPanel(this,section=section){navigate(AppPage.SETTINGS)},F,0,1f)
            AppPage.ABOUT->about(stack)
            AppPage.LICENSES->licenses(stack)
            AppPage.ROLES->error("RoleActivity owns this page")
        }
        root.requestApplyInsets()
    }
    private fun landing(stack:LinearLayout){
        val header=stack.put(row(),F,if(portraitMode)64 else 48)
        header.gap(20)
        header.put(ImageView(this).apply{setImageResource(R.drawable.mark)},32,32)
        header.gap(10);header.put(label("映柔",21,paper,true))
        header.gap(10);header.put(label("LUMINA",10,dim,true).apply{letterSpacing=.18f})
        header.gap()
        header.put(label("本机处理",12,dim))
        header.gap(20)
        val area=stack.put(row(portraitMode),F,0,1f)
        area.setPadding(dp(24),0,dp(24),0)
        val art=Halo(this).apply{contentDescription="选择本地视频";setOnClickListener{choose()}}
        area.put(art,if(portraitMode)F else 0,if(portraitMode)0 else F,1f)
        val buttons=row(true)
        buttons.put(label("打开视频",26,paper,true),F,42)
        val scope=RoleStore.book?.current?.let{"仅美颜 · "+it.name}
        val hint=scope?:if(RoleStore.failed)"角色库异常 · 保留原画" else "播放时自动美颜，原片保持不变"
        buttons.put(label(hint,14,if(scope!=null)accent else dim).apply{
            if(scope!=null || RoleStore.failed)tap{navigate(AppPage.ROLES)}
        },F,32)
        buttons.gap(if(portraitMode)24 else 12)
        buttons.put(action("打开本地视频","folder",true){choose()},F,54)
        buttons.gap(12)
        buttons.put(action("播放网络视频","link",false){navigate(AppPage.NETWORK)},F,54)
        val recent=prefs.getString("recent",null)
        if(recent!=null){
            buttons.gap(14)
            val resume=buttons.put(row(),F,48)
            resume.put(symbol("time","最近播放",dim,17),26,30)
            resume.gap(4)
            resume.put(label("继续播放  "+prefs.getString("title",""),13,dim).apply{gravity=Gravity.START or Gravity.CENTER_VERTICAL},0,44,1f)
            resume.tap{open(Uri.parse(recent),prefs.getLong("pos",0))}
            resume.put(symbol("exit","删除记录",dim,16).tap{forget(recent);prefs.edit().remove("recent").remove("title").remove("pos").apply();home()},44,44)
        }
        buttons.gap(if(portraitMode)32 else 12)
        val scroll=ScrollView(this).apply{isFillViewport=true;addView(buttons,F,W)}
        if(portraitMode)area.put(scroll,F,W) else area.put(scroll,0,F,1f)
    }
    private fun choose(){
        try{ startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type="video/*";addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        },77) }catch(e:ActivityNotFoundException){ toast("找不到文件选择器，请从相册分享视频到映柔") }
    }
    override fun onRequestPermissionsResult(code:Int,permissions:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(code,permissions,results)
        overlayLaunch.permissions(code)
    }
    override fun onActivityResult(code:Int,result:Int,data:Intent?){
        super.onActivityResult(code,result,data)
        if(code==ExportDialog.SAVE){
            exporting?.destination(if(result==RESULT_OK)data?.data else null)
            return
        }
        if(code==roleTab){
            val destination=data?.getStringExtra(AppPage.RESULT_PAGE)
            navigate(AppPage.tabs.find{it!=AppPage.ROLES && it.name==destination}?:AppPage.PLAY)
            return
        }
        overlayLaunch.result(code,result,data)
        if(code==77 && result==RESULT_OK){
            val u=data?.data?:return
            if(!valid(u))return
            runCatching{contentResolver.takePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION)}
            open(u)
        }
    }
    private fun link(stack:LinearLayout){
        val list=stack.pageList()
        list.groupTitle("视频直链")
        val input=EditText(this).apply{
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            hint="https://…/video.mp4";textSize=16f;setSingleLine()
            setTextColor(paper);setHintTextColor(dim);setPadding(dp(12),dp(10),dp(12),dp(10))
            background=shape(tile,12,0x40ffffff)
        }
        input.setText(address?.text)
        input.setSelection(input.length())
        input.imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_GO
        address=input
        list.put(input,F,54)
        list.gap(12)
        list.noteLine("支持 HTTP 或 HTTPS 的 MP4、M3U8 和 DASH 直链。普通网页链接无法直接播放。")
        list.gap(24)
        fun play(){
            val u=Uri.parse(input.text.toString().trim()).normalizeScheme()
            if(!valid(u) || u.scheme=="content"){input.error="请输入有效的视频直链";return}
            closeAddress()
            section=AppPage.PLAY
            root.requestApplyInsets()
            open(u)
        }
        input.setOnEditorActionListener{_,id,_->
            (id==android.view.inputmethod.EditorInfo.IME_ACTION_GO).also{go->if(go)play()}
        }
        list.put(action("开始播放","play",true,::play),F,54)
    }
    private fun about(stack:LinearLayout){
        val note="""映柔  ${BuildConfig.VERSION_NAME}  ·  个人自用版

本地文件通过系统选择器打开。人脸检测与美颜在本机运行，不上传画面。网络播放会连接填写的媒体服务器，建议使用 HTTPS。仅记忆上一条可持久读取的本地视频，可从首页删除。

播放中轻点画面显示控制栏，按住看原片。点对比依次切换双屏、水平轴和关闭。横版视频上下铺满，拖动任一画面可同步调整位置。水平轴可左右拖动白线。本地视频可导出原片、美颜或对比画面。双指缩放，放大后单指移动，点左侧还原。人脸过小、侧面或被遮挡时效果会减弱。建议使用 SDR 视频。暂不支持受保护的内容。

悬浮美颜通过系统屏幕共享处理其他应用的画面。高清稳定模式仅适用于单应用共享。轻点悬浮球切换预览与原应用，长按选角色、换风格或停止。双指调整预览小窗大小，单指拖动位置。框选预览的 × 返回悬浮条。切换到敏感内容前，请从悬浮条、通知或「悬浮美颜」页结束共享。

实验性补帧使用 Framegen 的运动估计网络。仅限个人使用与非商业研究，禁止销售或打包进付费产品。请保留原始模型及许可。

远景小脸由 YuNet 辅助定位。通用美颜和角色美颜使用 MediaPipe 自拍分割模型。角色库另用 SFace 核验身份。YuNet 与 SFace 在手机上用 ONNX Runtime 运行。在本机加密保存身份照、目标照和配对的缩略图、肤质光影统计、已存方案、人脸特征、角度、检测数据、轮廓和头像，可在角色库中删除。

AndroidX Media3、MediaPipe、LiteRT 使用 Apache 2.0 许可。美颜着色器与定位算法改编自柔光和 Face Beautifier。"""
        val list=stack.pageList()
        list.option("folder",AppPage.LICENSES.title){navigate(AppPage.LICENSES)}
        list.gap(10)
        list.noteLine(note,14,paper)
    }
    private fun licenses(stack:LinearLayout){
        val list=stack.pageList()
        for(file in assets.list("licenses").orEmpty()){
            list.option("info",file){
                val text=assets.open("licenses/"+file).bufferedReader().use{it.readText()}
                AlertDialog.Builder(this).setTitle(file).setMessage(text).setPositiveButton("关闭",null).show()
            }
        }
    }
    private fun desiredBuffer(source:Uri)=if(source.scheme=="content" && settings.on && !editor)
        localBufferSeconds() else 0

    private fun checkBuffer():Boolean{
        val src=uri?:return false
        if(film==null || exporting!=null)return false
        val current=local
        if(desiredBuffer(src)==(current?.seconds?:0) &&
            (current==null || current.flags==enhancements()) &&
            (current?.book==null || current.book===RoleStore.book))return false
        restartPlayback()
        return true
    }
    private fun restartPlayback(){
        val ex=player?:return
        val src=uri?:return
        val speed=ex.playbackParameters.speed
        val repeat=ex.repeatMode
        val next=settings.copy(motion=false,original=false)
        val window=framing
        val editing=editor
        val resume=resumePlay
        val at=ex.currentPosition
        val play=ex.playWhenReady
        release()
        settings=next;framing=window;resumePlay=resume
        startPlayer(src,at,play,editing)
        player?.repeatMode=repeat
        player?.setPlaybackSpeed(speed)
        film?.speed=speed
        updateWindow(window)
    }
    private fun closeEditor(){
        editor=false
        if(!checkBuffer())controls()
    }
    private fun open(source:Uri,at:Long=0,play:Boolean=true){
        release()
        startPlayer(source,at,play,false)
    }
    private fun startPlayer(source:Uri,at:Long,play:Boolean,editing:Boolean){
        root.removeAllViews();root.setBackgroundColor(Color.BLACK);uri=source;editor=editing;visible=true
        titleText=if(source.scheme=="content") "本地视频" else (source.host?:"网络视频")
        if(source.scheme=="content"){
            Thread{
                val n=runCatching{contentResolver.query(source,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {cur:Cursor->
                    if(cur.moveToFirst())cur.getString(0) else null
                }}.getOrNull()
                if(n!=null)ui.post{if(uri==source)titleText=n}
            }.start()
        }
        val buffer=desiredBuffer(source).takeIf{it>0}?.let{LocalBuffer(it,settings,enhancements())}
        local=buffer
        val ex=if(buffer==null)ExoPlayer.Builder(this).build()
            else ExoPlayer.Builder(this,buffer.factory(this)).build()
        player=ex
        ex.setAudioAttributes(AudioAttributes.DEFAULT,true)
        ex.setHandleAudioBecomingNoisy(true)
        ex.setWakeMode(C.WAKE_MODE_NONE)
        waitingSurface=true
        // Do not advance audio or short clips while the GL program is still linking.
        val video=Film(this,{surface->
            if(player===ex && plain==null){
                ex.setVideoSurface(surface)
                if(waitingSurface){waitingSurface=false;ex.prepare()}
            }
        },{if(player===ex)toast(it)},{if(player===ex){
            if(buffer!=null)bufferError() else fallback()
        }},packed=buffer!=null)
        film=video;video.strength=settings;add(video)
        gestures()
        ex.addListener(object:Player.Listener{
            override fun onVideoSizeChanged(s:VideoSize){
                if(s.width<1||s.height<1)return
                movieSize=when{
                    buffer==null->Pair((s.width*s.pixelWidthHeightRatio).roundToInt(),s.height)
                    buffer.stacked->Pair(s.width,s.height/2)
                    else->Pair(s.width/2,s.height)
                }
                video.sourceSize=movieSize;video.requestRender();sizePlain()
            }
            override fun onTracksChanged(tracks:Tracks){
                if(plain!=null || buffer!=null)return
                for(g in tracks.groups)if(g.type==C.TRACK_TYPE_VIDEO) for(i in 0 until g.length){
                    if(!g.isTrackSelected(i))continue
                    val tr=g.getTrackFormat(i).colorInfo?.colorTransfer
                    if(tr==C.COLOR_TRANSFER_ST2084||tr==C.COLOR_TRANSFER_HLG)fallback("HDR 视频使用原画播放")
                }
            }
            override fun onIsPlayingChanged(isPlaying:Boolean) {
                video.running=isPlaying
                root.keepScreenOn=isPlaying
                if(isPlaying)schedule() else {film?.requestRender();show(true)}
                sync?.invoke()
            }
            override fun onPlaybackStateChanged(state:Int){sync?.invoke()}
            override fun onPositionDiscontinuity(oldPosition:Player.PositionInfo,newPosition:Player.PositionInfo,reason:Int){
                if(reason==Player.DISCONTINUITY_REASON_SEEK || reason==Player.DISCONTINUITY_REASON_AUTO_TRANSITION)film?.flush()
            }
            override fun onPlayerError(error:PlaybackException){
                Log.w("Lumina","Playback error "+error.errorCodeName)
                if(player!==ex)return
                if(buffer!=null){bufferError();return}
                if(error.errorCode in 4000..4999 && plain==null){
                    fallback();ex.prepare();return
                }
                val msg=when{
                    error.errorCode in 6000..6999 -> "无法播放受保护的视频。"
                    error.errorCode in 4000..4999 -> "设备无法解码此视频，请尝试 H.264 格式。"
                    source.scheme=="content" -> "文件已移动、读取权限过期或格式不支持，请重新选择视频。"
                    else -> "请检查网络和直链是否有效。需要登录的网页、过期链接或受保护的视频可能无法播放。"
                }
                warning?.dismiss()
                warning=AlertDialog.Builder(this@MainActivity).setTitle("无法播放").setMessage(msg)
                    .setPositiveButton("重试"){_,_->ex.prepare();ex.play()}
                    .setNegativeButton("返回首页"){_,_->leave()}.setOnCancelListener{leave()}.show()
            }
        })
        val item=MediaItem.Builder().setUri(source)
        val path=source.path.orEmpty().lowercase()
        if(path.endsWith(".m3u8"))item.setMimeType(MimeTypes.APPLICATION_M3U8)
        if(path.endsWith(".mpd"))item.setMimeType(MimeTypes.APPLICATION_MPD)
        ex.setMediaItem(item.build(),max(0,at))
        controls()
        ex.playWhenReady=play
        ui.post(tick)
    }
    private fun bufferError(){
        player?.pause()
        root.keepScreenOn=false
        if(warning?.isShowing==true)return
        warning=AlertDialog.Builder(this).setTitle("无法完成预渲染")
            .setMessage("请确认视频为普通 SDR 格式，并检查设备解码、编码和可用内存。可缩短缓冲时间，或关闭缓冲切回实时播放。")
            .setPositiveButton("关闭缓冲"){_,_->
                debugPrefs().edit().putInt(LOCAL_BUFFER,0).apply()
                restartPlayback()
            }.setNeutralButton("设置"){_,_->debugSettings()}
            .setNegativeButton("返回首页"){_,_->leave()}.show()
    }
    private fun fallback(msg:String="已切换到兼容播放，美颜暂不可用"){
        val ex=player?:return
        if(plain!=null)return
        ex.clearVideoSurface()
        film?.let {it.dispose();root.removeView(it)};film=null
        plain=SurfaceView(this).also {
            root.addView(it,0,FrameLayout.LayoutParams(F,F,Gravity.CENTER))
            ex.setVideoSurfaceView(it)
        }
        if(waitingSurface){waitingSurface=false;ex.prepare()}
        editor=false;sizePlain();controls();toast(msg)
    }
    private fun sizePlain(){
        val v=plain?:return
        val (w,h)=movieSize
        if(w*h==0 || root.width<1)return
        val k=min((root.width-root.paddingLeft-root.paddingRight).toFloat()/w,(root.height-root.paddingTop-root.paddingBottom).toFloat()/h)
        v.layoutParams=FrameLayout.LayoutParams((k*w).roundToInt(),(k*h).roundToInt(),Gravity.CENTER)
        v.post{if(plain===v)updateWindow(framing)}
    }
    private fun saveRecent(){
        val u=uri?:return;val ex=player?:return
        if(u.scheme!="content"||ex.duration<=0L)return
        if(contentResolver.persistedUriPermissions.none{it.uri==u && it.isReadPermission})return
        val old=prefs.getString("recent",null)
        if(old!=null && old!=u.toString())forget(old)
        val current=if(ex.duration-ex.currentPosition<1600L)0 else ex.currentPosition
        prefs.edit().putString("recent",u.toString()).putString("title",titleText).putLong("pos",current).apply()
    }
    private fun forget(old:String){
        runCatching{contentResolver.releasePersistableUriPermission(Uri.parse(old),Intent.FLAG_GRANT_READ_URI_PERMISSION)}
    }
    private fun release(){
        val active=exporting
        exporting=null;active?.close()
        warning?.dismiss();warning=null
        enrollment?.dismiss();enrollment=null
        saveRecent()
        ui.removeCallbacks(tick);ui.removeCallbacks(hide)
        sync=null;bars.clear();root.keepScreenOn=false
        val old=player;player=null;local=null
        old?.release();film?.dispose();film=null;plain=null;uri=null
        movieSize=Pair(0,0);scrubbing=false;framing=VideoWindow()
        settings=settings.copy(comparison=Comparison.OFF,original=false,motion=false)
        resumePlay=false
    }
    private fun leave(){
        release();home()
        if(pinned){pinned=false;requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED}
    }
    override fun onBackPressed(){
        when{
            editor->closeEditor()
            player!=null->leave()
            section!=AppPage.PLAY->navigate(requireNotNull(section.back))
            else->super.onBackPressed()
        }
    }
    override fun onPause(){
        resumed=false
        exporting?.foreground(false)
        resumePlay=player?.playWhenReady==true;player?.pause()
        saveRecent();super.onPause()
    }
    override fun onResume(){
        super.onResume()
        resumed=true
        exporting?.foreground(true)
        if(resumePlay && exporting==null)player?.play()
        resumePlay=false
    }
    override fun onDestroy(){debugDialog?.dismiss();release();super.onDestroy()}

    private fun schedule(){ui.removeCallbacks(hide);if(player?.isPlaying==true && !editor)ui.postDelayed(hide,3900)}
    private fun show(on:Boolean){
        visible=on
        bars.forEach{it.visibility=if(on)View.VISIBLE else View.GONE}
        if(on){sync?.invoke();schedule()} else ui.removeCallbacks(hide)
    }
    private fun videoSize()=VideoSizePx(touch.width,touch.height,movieSize.first,movieSize.second,
        film!=null && settings.mode==Comparison.DUAL)
    private fun updateWindow(next:VideoWindow){
        framing=next
        film?.window=next
        restore.visibility=if(next.canReset)View.VISIBLE else View.GONE
        // HDR/decoder fallback has its own fitted SurfaceView.
        plain?.let { v->
            val size=videoSize()
            if(!size.valid)return
            val area=size.crop(next)
            v.scaleX=next.zoom;v.scaleY=next.zoom
            v.translationX=(.5f-area.u-area.du/2)*v.width*next.zoom
            v.translationY=(.5f-area.v-area.dv/2)*v.height*next.zoom
        }
    }
    private fun gestures(){
        touch=FrameLayout(this).apply{
            isMotionEventSplittingEnabled=false
            addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->if(plain!=null)sizePlain()}
        }
        add(touch)
        restore=label("还原",13,paper,true).apply{
            contentDescription="还原视频大小和位置"
            visibility=View.GONE
            tap(0x85312b42.toInt(),24,0x48ffffff){updateWindow(framing.reset());schedule()}
        }
        touch.addView(restore,FrameLayout.LayoutParams(dp(48),dp(48),Gravity.LEFT or Gravity.CENTER_VERTICAL)
            .apply{leftMargin=dp(10)})
        touch.setOnTouchListener(VideoGestures(touch,::videoSize,{framing},::updateWindow,
            {film!=null && settings.mode==Comparison.AXIS},
            {if(editor)closeEditor() else show(!visible)},::toggle,
            {held->
                if(film!=null && (settings.on || settings.original || debugOptions().active)){
                    adjust(settings.copy(original=held))
                    if(held)touch.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
            }))
    }
    private fun exportVideo(){
        val input=uri?.takeIf{it.scheme=="content"}?:return
        val ex=player?:return
        if(exporting!=null)return
        val restart=ex.playWhenReady
        val at=ex.currentPosition
        val buffer=local
        // videoFormat can describe the packed two-pane buffer. Estimate
        // from the selected source track, which is also what we export.
        val video=ex.currentTracks.groups.firstNotNullOfOrNull{group->
            if(group.type!=C.TRACK_TYPE_VIDEO)null
            else (0 until group.length).firstOrNull{group.isTrackSelected(it)}?.let{group.getTrackFormat(it)}
        }?:ex.videoFormat.takeIf{buffer==null}
        ex.pause()
        var waitForStop:(()->Unit)?=null
        val sheet=ExportDialog(this,input,titleText,preset,settings,framing,film!=null,
            ex.duration,at,video,ex.audioFormat,beforeRender={
                if(waitForStop==null)waitForStop=buffer?.stopForExport(ex)
                waitForStop
            }){
            if(exporting!=null && player===ex){
                exporting=null
                if(waitForStop!=null && !isFinishing){
                    ex.seekTo(at)
                    ex.prepare()
                }
                if(restart && !isFinishing){
                    if(resumed)ex.play() else resumePlay=true
                }
                show(true)
            }
        }
        exporting=sheet
        sheet.show()
    }
    private fun toggle(){
        val p=player?:return
        if(p.playWhenReady && p.playbackState!=Player.STATE_ENDED)p.pause() else {if(p.playbackState==Player.STATE_ENDED)p.seekToDefaultPosition();p.play()}
        show(true)
    }
    private fun stamp(ms:Long):String{
        if(ms<0)return "--:--"
        val t=ms/1000
        return if(t<3600)String.format(Locale.US,"%02d:%02d",t/60,t%60)
          else String.format(Locale.US,"%d:%02d:%02d",t/3600,(t/60)%60,t%60)
    }
    private fun controls(){
        val ex=player?:return
        bars.forEach{root.removeView(it)};bars.clear()
        val stack=row(true).apply{gravity=Gravity.BOTTOM;isClickable=true}
        val landscape=!portraitMode
        val side=editor && landscape
        val pad=dp(if(landscape)12 else 16)
        val top=row().apply {
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0xcb000000.toInt(),0x00000000))
            setPadding(dp(6),0,dp(10),dp(6))
        }
        top.put(symbol("back","返回首页").tap{leave()},46,46)
        val name=top.put(label(titleText,15,paper,true).apply{gravity=Gravity.CENTER_VERTICAL},0,44,1f)
        val status=top.put(label("",12,accent,true).apply{setPadding(dp(11),0,dp(11),0)},W,32)
        status.tap(0x8829213b.toInt(),17){if(film!=null){adjust(settings.copy(on=!settings.on,comparison=Comparison.OFF));remember();checkBuffer();schedule()}}
        top.gap(4)
        if(film!=null)top.put(symbol("settings","设置，播放缓冲、截图与延迟、调试显示",paper,20).tap{debugSettings()},40,44)
        val roleKey=top.put(symbol("role","选择美颜角色").tap{roles()},40,44)
        val compare=top.put(symbol("split","切换对比模式").tap{
            if(film==null){toast("兼容播放模式");return@tap}
            val mode=settings.mode.next()
            adjust(settings.copy(on=true,comparison=mode));remember();checkBuffer();schedule()
            toast(when(mode){
                Comparison.OFF->"已关闭对比"
                Comparison.DUAL->if(movieSize.first>movieSize.second)"双屏 · 上原片，下美颜，拖动画面调整位置" else "双屏 · 左原片，右美颜"
                Comparison.AXIS->"水平轴 · 左原片，右美颜，拖动白线调整"
            })
        },44,44)
        val transport=row()
        val play=transport.put(symbol("play","播放或暂停",paper,24).tap{toggle()},42,46)
        val position=transport.put(label("00:00",12),W,40)
        val seek=transport.put(SeekBar(this).apply{
            max=10000
            progressTintList=ColorStateList.valueOf(accent)
            thumbTintList=ColorStateList.valueOf(paper)
            contentDescription="播放进度"
        },0,44,1f)
        val duration=transport.put(label("--:--",12),W,40)
        transport.gap(6)
        val full=transport.put(symbol(if(landscape)"shrink" else "expand","横竖屏切换",paper,20).tap{
            pinned=true
            requestedOrientation=if(landscape)ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        },39,44)
        seek.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(v:SeekBar,value:Int,byUser:Boolean){
                if(byUser && ex.duration>0)position.text=stamp(ex.duration*value/10000)
            }
            override fun onStartTrackingTouch(v:SeekBar){scrubbing=true;ui.removeCallbacks(hide)}
            override fun onStopTrackingTouch(v:SeekBar){
                if(ex.duration>0 && ex.isCurrentMediaItemSeekable){
                    val target=ex.duration*v.progress/10000
                    ex.seekTo(if(local==null)target else min(target,ex.duration-1))
                }
                scrubbing=false;schedule()
            }
        })
        val actions=row()
        val compact=resources.configuration.screenWidthDp<380
        val edit=row().apply{
            put(symbol("beauty","美颜",ink,18),25,28)
            put(label("美颜",14,ink,true),42,32)
            tap(accent,21){if(film==null)toast("此视频使用兼容播放") else{
                editor=true;adjust(settings.copy(on=true));remember();if(!checkBuffer())controls()
            }}
        }
        actions.put(edit,if(compact)72 else 90,40);if(film==null)actions.gap()
        if(film!=null)actions.put(label("采集",14).apply{contentDescription="采集当前原片为角色身份照"}.tap{
            val video=film?:return@tap
            ex.pause()
            video.captureReference{frame->
                if(video===film && !isFinishing && !isDestroyed){
                    if(frame==null)toast("请在原片画面稳定后重试")
                    else if(enrollment==null)enrollment=captureDialog(frame)?.apply{
                        setOnDismissListener{if(enrollment===this)enrollment=null}
                    }
                }
            }
        },0,42,1f)
        if(uri?.scheme=="content")actions.put(label("导出",14,accent,true).apply{
            contentDescription="导出本地视频"
        }.tap{exportVideo()},0,42,1f)
        val speed=actions.put(label("",14,paper,true).tap{
            val speeds=floatArrayOf(.5f,.75f,1f,1.25f,1.5f,2f)
            AlertDialog.Builder(this).setTitle("播放速度")
                .setSingleChoiceItems(speeds.map{decimal(it)+" 倍"}.toTypedArray(),speeds.indexOfFirst{it==ex.playbackParameters.speed}){d,i->
                    film?.speed=speeds[i];ex.setPlaybackSpeed(speeds[i]);d.dismiss();show(true);sync?.invoke()
                }.show()
        },if(compact)46 else 52,42)
        val loop=actions.put(label("循环",14).tap{
            ex.repeatMode=if(ex.repeatMode==Player.REPEAT_MODE_ONE)Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
            sync?.invoke();schedule()
        },if(compact)44 else 50,42)
        val boost=actions.put(label("补帧",14).tap{
            if(film==null)return@tap
            if(local!=null){debugSettings();return@tap}
            if(settings.motion)adjust(settings.copy(motion=false))
            else AlertDialog.Builder(this).setTitle("AI 补帧 · 实验功能")
                .setMessage("适合 12–30 帧的普通视频，请使用原速。会额外消耗电量，可能出现重影或少量延迟。处理过慢时自动回到原帧率。\n\nFramegen 模型仅供个人使用和非商业研究。")
                .setNegativeButton("取消",null).setPositiveButton("本次开启"){_,_->
                    if(player===ex){ex.setPlaybackSpeed(1f);film?.speed=1f;adjust(settings.copy(motion=true));show(true)}
                }.show()
            schedule()
        },if(compact)44 else 50,42)
        val panel=if(editor)makePanel() else null
        stack.setPadding(pad,dp(if(editor)2 else 25),pad,dp(if(landscape)8 else 16))
        stack.background=if(!editor || side) GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0x00000000,0xac000000.toInt(),0xf30d0c14.toInt()))
            else shape(ink,0)
        stack.put(transport,F,46)
        if(!editor)stack.put(actions,F,52)
        if(editor && !side)stack.put(panel!!,F,W)
        val right=if(side)dp(min(330,(resources.configuration.screenWidthDp*.47f).toInt())) else 0
        add(top,F,62,Gravity.TOP);bars.add(top)
        add(stack,F,W,Gravity.BOTTOM);bars.add(stack)
        if(side){
            val scroll=ScrollView(this).apply{setBackgroundColor(ink);setPadding(dp(13),dp(12),dp(13),dp(12));addView(panel)}
            add(scroll,rightToDp(right),F,Gravity.END)
            bars.add(scroll)
            for(bar in listOf(top,stack)) (bar.layoutParams as FrameLayout.LayoutParams).rightMargin=right
            full.visibility=View.GONE
        }
        val f=film
        touch.layoutParams=FrameLayout.LayoutParams(F,F)
        if(f!=null) {
            val bottom=if(editor&&!side)dp(BeautyPanel.HEIGHT+64) else 0
            f.layoutParams=FrameLayout.LayoutParams(F,F).apply{
                rightMargin=right
                bottomMargin=bottom
                if(editor && !side)topMargin=dp(55)
            }
            touch.layoutParams=FrameLayout.LayoutParams(f.layoutParams as FrameLayout.LayoutParams)
            if(bottom>0)stack.post {
                if(stack.isAttachedToWindow && editor && f===film){
                    val lp=f.layoutParams as FrameLayout.LayoutParams
                    lp.bottomMargin=stack.height;f.layoutParams=lp
                    touch.layoutParams=FrameLayout.LayoutParams(lp)
                }
            }
        }
        val loading=ProgressBar(this).apply{indeterminateTintList=ColorStateList.valueOf(accent)}
        add(loading,34,34);bars.add(loading)
        val fill=label("",13,paper,true).apply{
            background=shape(0xcc151322.toInt(),16)
            setPadding(dp(14),0,dp(14),0)
        }
        add(fill,W,36);bars.add(fill)
        fill.translationY=dp(46).toFloat()
        sync={
            if(titleText!=name.text.toString())name.text=titleText
            play.glyph=if(ex.playWhenReady && ex.playbackState!=Player.STATE_ENDED)"pause" else "play"
            val length=ex.duration
            seek.isEnabled=length>0 && ex.isCurrentMediaItemSeekable
            if(!scrubbing){
                position.text=stamp(ex.currentPosition)
                seek.progress=if(length>0)(10000L*ex.currentPosition/length).toInt() else 0
                val through=local?.renderedMs?:ex.bufferedPosition
                seek.secondaryProgress=if(length>0)(10000L*through/length).toInt() else 0
            }
            duration.text=if(ex.isCurrentMediaItemLive)"直播" else stamp(length)
            val buffer=local
            val waiting=waitingSurface || ex.playbackState==Player.STATE_BUFFERING
            loading.visibility=if(waiting)View.VISIBLE else View.GONE
            fill.visibility=if(waiting && buffer!=null)View.VISIBLE else View.GONE
            if(buffer!=null){
                fill.text=bufferStatus(buffer.seconds,buffer.progress,buffer.frames)
                root.keepScreenOn=ex.isPlaying || (waiting && ex.playWhenReady)
            }
            speed.text=decimal(ex.playbackParameters.speed)+"×"
            loop.setTextColor(if(ex.repeatMode==Player.REPEAT_MODE_ONE)accent else paper)
            boost.contentDescription=if(buffer==null)"补帧" else "播放缓冲 ${buffer.seconds} 秒，点按设置"
            boost.setTextColor(if(settings.motion || buffer!=null)accent else paper)
            boost.text=when{
                buffer!=null -> "${buffer.seconds} 秒"
                settings.motion && settings.compare -> "已暂缓"
                settings.motion && film?.unavailable==true -> "已降级"
                settings.motion && film?.boosting==true -> "补帧 +"
                else -> "补帧"
            }
            compare.tint=if(settings.compare)accent else paper
            compare.glyph=if(settings.mode==Comparison.DUAL)"dual" else "split"
            compare.contentDescription="对比 · ${settings.mode.title}，点按切换到${settings.mode.next().title}"
            val role=RoleStore.book?.current
            roleKey.tint=if(role!=null)accent else paper
            roleKey.contentDescription=role?.let{"仅美颜 "+it.name}?:"选择美颜角色"
            status.text=when {
                film==null -> "兼容播放"
                !settings.on || settings.original || settings.amount==0 -> "原画"
                RoleStore.failed -> "角色库异常"
                local!=null -> preset
                film!!.count>0 -> "✦  "+preset
                film!!.count<0 -> "加载中"
                role!=null -> "等待角色"
                else -> "美颜已开"
            }
            status.setTextColor(if(settings.on && !settings.original)accent else paper)
        }
        show(true);sync?.invoke();root.post{sizePlain()}
    }
    private fun rightToDp(n:Int)=(n/resources.displayMetrics.density).roundToInt()
    private fun decimal(f:Float)=f.toString().removeSuffix(".0")
    private fun makePanel()=BeautyPanel(this,page,makeupLevels,
        current={settings},preset={preset},
        change={name,next->preset=name;adjust(next)},
        save=::remember,done=::closeEditor)
}
