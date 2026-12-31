package cn.lumina.player

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.*
import android.view.WindowManager.LayoutParams as Params
import android.widget.*
import kotlin.math.*

@Suppress("DEPRECATION")
internal class OverlayWindow(
    private val ctx:Context,
    private val sharing:Sharing,
    private val connect:(CaptureInput,Surface)->Unit,
    private val disconnect:()->Unit,
    private val stop:()->Unit,
    private val guard:(()->Unit)->Unit,
    private val touchStatus:(Boolean)->Unit
):OverlaySession {
    private val single=sharing.appOnly
    private val fixed=Build.VERSION.SDK_INT<=28
    private val wm=ctx.getSystemService(WindowManager::class.java)
    private val prefs=ctx.getSharedPreferences("floating-looks",Context.MODE_PRIVATE)
    private val saved=if(prefs.contains("preset"))prefs.all else ctx.getSharedPreferences("looks",Context.MODE_PRIVATE).all
    private val restored=Look.restore(saved)
    private val levels=MakeupLevels(saved)
    private var name=restored.first
    private var controls=Controls(restored.second,amount=(saved["amount"] as? Int ?: 100).coerceIn(0,100))
    private val page=BeautyPage()
    private var full=displayBounds()
    private var safeArea=available()
    private var room=safeArea
    private fun source(w:Int,h:Int,region:Box=Box(0,0,w,h))=
        CaptureInput(w,h,region,legacy=fixed)
    private var input=source(full.w,full.h)
    private var root:View?=null
    private var selection:RegionPicker?=null
    private val protection=ctx.captureFlags(overlay=true)
    private val roles=OverlayRoles(ctx,protection)
    private var roleIcon:Symbol?=null
    private val roleChanged:()->Unit={
        val selected=RoleStore.book?.current
        roleIcon?.apply{
            tint=if(selected==null)paper else accent
            contentDescription=selected?.let{"选择美颜角色，当前仅 "+it.name}?:"选择美颜角色"
        }
    }
    private var film:Film?=null
    private var sink:Surface?=null
    private var picker:AppPicker?=null
    private var status:TextView?=null
    private var cover:TextView?=null
    private var recovery:PreviewRecovery?=null
    private var panel:BeautyPanel?=null
    private var header:LinearLayout?=null
    private var fit:TextView?=null
    private var compare:Symbol?=null
    private var framing=VideoWindow()
    private var toolbar:PreviewToolbar?=null
    private var touchEntry:View?=null
    private var touch:PreviewTouchLayer?=null
    private var sizeConfirmed=false
    private var debugButton:View?=null
    private var debugPage:DebugPanel?=null
    private var expand:Symbol?=null
    private var large=false
    private var fill=true
    private var editing=false
    private var pausedForPanel=false
    private var resizing=false
    private var revision=0
    private var visible=true
    private var position:Box?=null
    private var lastPreview:Box?=null
    private var outline:View?=null
    private var canResume=false
    private var unregisterBack:(()->Unit)?=null
    private val hide=Runnable{if(large && !editing)chrome(false)}
    private val rail get()=ctx.dp(40)
    private val minDockH get()=if(fixed)rail+ctx.dp(BeautyPanel.HEIGHT) else ctx.dp(116)
    private val immersive get()=large && single && film!=null

    private fun displayBounds():Box {
        if(Build.VERSION.SDK_INT>=30){
            val bounds=wm.maximumWindowMetrics.bounds
            return Box(0,0,bounds.width(),bounds.height())
        }
        val p=Point()
        wm.defaultDisplay.getRealSize(p)
        return Box(0,0,p.x,p.y)
    }
    private fun available():Box {
        if(Build.VERSION.SDK_INT>=30){
            val i=wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return Box(i.left,i.top,full.w-i.left-i.right,full.h-i.top-i.bottom)
        }
        val size=Point()
        wm.defaultDisplay.getSize(size)
        val top=ctx.dp(26)
        return Box(0,top,size.x,max(1,size.y-top))
    }
    private fun params(b:Box):Params {
        val focus=if(immersive)Params.FLAG_FULLSCREEN or Params.FLAG_ALT_FOCUSABLE_IM or
            Params.FLAG_KEEP_SCREEN_ON else Params.FLAG_NOT_FOCUSABLE
        val flags=focus or Params.FLAG_LAYOUT_IN_SCREEN or Params.FLAG_HARDWARE_ACCELERATED or
            (if(single || film!=null)protection else 0)
        return Params(b.w,b.h,Params.TYPE_APPLICATION_OVERLAY,flags,PixelFormat.TRANSLUCENT).apply{
            gravity=Gravity.TOP or Gravity.LEFT
            x=b.x;y=b.y
            if(Build.VERSION.SDK_INT>=30){
                layoutInDisplayCutoutMode=Params.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                setFitInsetsTypes(0)
            }else if(Build.VERSION.SDK_INT>=28)layoutInDisplayCutoutMode=Params.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }
    private fun show(v:View,b:Box){
        check(root==null)
        wm.addView(v,params(b))
        root=v
        position=b
    }
    private fun move(b:Box,force:Boolean=false){
        val current=root?:return
        if(!force && b==position)return
        val changedWidth=position?.w!=b.w
        position=b
        wm.updateViewLayout(current,params(b))
        if(film!=null && (force || changedWidth))fitToolbar(b)
    }
    private fun detach(){
        clearOutline()
        selection=null
        val old=root
        root=null
        try{
            roles.dismiss()
            roleIcon=null
            old?.removeCallbacks(hide)
            unregisterBack?.invoke()
            unregisterBack=null
            if(sink!=null || picker!=null)disconnect()
            picker?.release();picker=null
            sink=null
            recovery=null
            film?.onLayerReady=null
            film?.dispose()
            debugButton=null;debugPage=null
            compare=null;toolbar=null
            film=null;status=null;cover=null;panel=null;expand=null;fit=null;header=null
        }finally{
            touch?.let{it.close();touchStatus(false)}
            touch=null;touchEntry=null
            position=null;editing=false
            pausedForPanel=false;resizing=false;revision++
            old?.let{wm.removeViewImmediate(it)}
        }
    }
    override fun close(){
        RoleStore.unwatch(roleChanged)
        detach()
    }
    override fun start(){
        RoleStore.watch(ctx,roleChanged)
        if(sharing.framed)compact() else preview()
    }
    private fun button(key:String,desc:String,action:()->Unit)=
        ctx.symbol(key,desc,paper,18).apply{
            tap{if(isAttachedToWindow)guard(action)}
        }

    private fun roleButton()=button("role","选择美颜角色"){
        roles.toggle(if(!single && film!=null)dock()?:safeArea else safeArea)
        chrome(true)
    }.also{roleIcon=it;roleChanged()}

    private fun closePreview(){
        if(sharing.closePreview()==PreviewExit.STOP){stop();return}
        controls=controls.copy(comparison=Comparison.OFF)
        framing=VideoWindow()
        // Cancel this selection only. The compact bar owns the session's ×.
        canResume=false
        lastPreview=null
        input=source(input.width,input.height)
        compact()
    }

    private fun compact(){
        if((canResume || !sharing.framed) && film!=null && !large && !editing)lastPreview=position
        // The small window uses pinch for window sizing, so never restore
        // a fullscreen video zoom that cannot be undone there.
        if(large)framing=framing.reset()
        detach()
        large=false;fill=true
        val area=available()
        val line=ctx.row().apply{
            background=ctx.shape(ink,22,plum)
            val handle=put(ctx.symbol("grip","拖动悬浮条",dim,19),38,40)
            drag(handle,{available()}){}
            if(canResume || !sharing.framed)put(ctx.label("继续",13,accent,true).tap{guard{preview()}},52,40)
            if(sharing.framed)put(ctx.label("框选",14,ink,true).tap(accent,18){guard{pick()}},60,34)
            put(roleButton(),40,40)
            put(button("exit","结束共享",stop),40,40)
        }
        val width=ctx.dp(if(!sharing.framed)174 else if(canResume)234 else 184)
        show(line,area.place(width,ctx.dp(44),area.right-width-ctx.dp(8),area.y+area.h*2/3))
    }

    private fun pick(){
        detach()
        lateinit var select:RegionPicker
        fun complete(action:()->Unit){
            // Leave dispatchTouchEvent before removing AppPicker. Ignore a
            // queued result if rotation or service shutdown replaced it.
            select.post{if(selection===select)guard(action)}
        }
        select=RegionPicker(ctx,safeArea,{complete{compact()}}){absolute->
            complete{
                val region=if(single)picker?.toSource(absolute) else absolute
                when{
                    region==null || !region.inside(Box(0,0,input.width,input.height))->
                        toast("请在视频画面中框选")
                    !single && available().dock(region,ctx.dp(10),ctx.dp(210),minDockH)==null->
                        toast("请缩小选区，为预览留出空间")
                    else->{
                        framing=VideoWindow()
                        input=source(input.width,input.height,region)
                        canResume=true;large=false;lastPreview=null
                        preview()
                    }
                }
            }
        }
        selection=select
        if(!single){show(select,full);return}
        // The system projects only the chosen app. Draw its actual buffers
        // behind the picker, so a split-screen or letterboxed app maps exactly.
        val app=AppPicker(ctx,select,input,guard,connect,disconnect)
        picker=app
        show(app,full)
    }

    private fun newFilm(interactive:Boolean=false):Film {
        lateinit var video:Film
        video=Film(ctx,{s->
            if(film===video)guard{attach(s)}
        },{toast(it)},{if(film===video){toast("无法初始化美颜画面");stop()}})
        film=video
        video.setSecure(protection!=0)
        // Interaction always uses live frames. Leave the saved delay untouched.
        if(!interactive)video.bindSharing(sharing)
        video.captureHidden=!visible
        video.strength=controls
        video.window=framing
        return video
    }

    private fun touchAllowed()=controls.allowsPreviewTouch && large && single && visible && sizeConfirmed && !resizing &&
        !editing && debugPage==null && recovery==null && OverlayService.active &&
        !ctx.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked

    private fun updateWindow(next:VideoWindow){
        framing=next
        film?.window=next
        updateFit()
    }

    private fun changeMode(next:Controls){
        controls=next
        val video=film?:return
        if(!controls.compare || !framing.enlarged)updateWindow(framing.reset())
        video.configure(controls)
        compare?.showComparison(controls.mode)
        video.fillScreen=previewFill
        refresh()
        chrome(true)
    }

    private fun nextComparison(){
        changeMode(controls.nextComparison())
        toast(controls.mode.hint(input.videoW>input.videoH))
    }

    // Only the current projection notification can reach this path while
    // Android is delivering gestures to the original app. preview() closes
    // the touch layer, cancels queued strokes and restores the saved delay.
    fun compareFromTouch(){
        if(touch==null || !touchAllowed())return
        preview()
        nextComparison()
    }

    private fun enterTouch(){
        if(!controls.allowsPreviewTouch)return
        val service=PreviewTouchService.connected
        val target=sharing.touchTarget(full,safeArea,input)
        when{
            service==null->toast("请先在「悬浮美颜 → 小窗触控透传」开启无障碍服务")
            !touchAllowed() || film?.receivedCapture!=true->toast("请等待共享应用画面就绪")
            target==null->toast("无法定位共享画面，请将原应用切换到全屏")
            else->{
                detach()
                val video=newFilm(interactive=true)
                video.fillScreen=fill
                val layer=PreviewTouchLayer(service,full,safeArea,target,{
                    film===video && touchAllowed() && video.receivedCapture
                }){message->
                    if(film===video)guard{
                        preview()
                        chrome(true)
                        message?.let{toast(it)}
                    }
                }
                touch=layer
                video.onLayerReady={id->
                    if(film===video && id==video.layerEpoch)video.captureCrop?.let{layer.ready(it)}
                }
                try{
                    layer.show(video,protection)
                    touchStatus(true)
                }catch(e:RuntimeException){
                    preview()
                    chrome(true)
                    toast("无法显示触控窗口，请检查无障碍服务")
                }
            }
        }
    }

    private fun preview(forEditor:Boolean=false){
        detach()
        room=if(single)safeArea else dock() ?: run{
            canResume=false
            compact()
            return
        }
        val body=FrameLayout(ctx).apply{isMotionEventSplittingEnabled=false}
        val line=ctx.row()
        header=line
        val label=ctx.label(name,13,accent,true)
        status=label
        label.contentDescription="拖动悬浮窗，点击切换原画"
        label.setOnClickListener {
            changeMode(controls.toggleBeauty())
        }
        line.put(label,0,40,1f)
        fit=ctx.label("完整",13,paper,true).tap{
            if(controls.compare)updateWindow(framing.reset())
            else{
                fill=!fill
                film?.fillScreen=previewFill
                updateFit()
            }
            chrome(true)
        }.also{line.put(it,44,40)}
        line.put(ctx.label("美颜",13,ink,true).tap(accent,14){
            guard{editor(!editing)}
        },48,30).apply{
            contentDescription="美颜，长按刷新预览"
            setOnLongClickListener{
                if(isAttachedToWindow && visible && !editing && !resizing)guard{restartPreview()}
                true
            }
        }
        line.put(roleButton(),36,40)
        compare=line.put(button("split","切换对比模式",::nextComparison),36,40)
        compare?.showComparison(controls.mode)
        debugButton=line.put(button("settings","设置 · 截图与延迟"){
            if(editing)editor(false)
            if(debugPage!=null)return@button
            chrome(false)
            val page=DebugPanel(ctx,sharing){closeDebug()}
            debugPage=page
            body.addView(page,FrameLayout.LayoutParams(min(ctx.dp(350),safeArea.w),
                min(ctx.dp(460),if(safeArea.h>safeArea.w)safeArea.h*2/3 else safeArea.h),Gravity.BOTTOM or Gravity.END).apply{
                if(immersive){rightMargin=full.right-safeArea.right;bottomMargin=full.bottom-safeArea.bottom}
            })
        },36,40)
        expand=button("expand",if(single)"全屏" else "净屏",::toggleSize).also{line.put(it,36,40)}
        line.put(button("minimize","收起并暂停取帧"){compact()},36,40)
        line.put(button("exit",if(sharing.framed)"关闭预览，返回框选" else "结束共享",::closePreview),36,40)
        val surface=FrameLayout(ctx).apply{setBackgroundColor(Color.BLACK)}
        val video=newFilm()
        surface.addView(video,F,F)
        val hidden=ctx.label("请返回共享的视频应用",14,dim).apply{
            setBackgroundColor(ink)
            visibility=if(visible)View.GONE else View.VISIBLE
        }
        cover=hidden
        video.onLayerReady={id->
            if(film===video && visible && video.layerEpoch==id && recovery?.presented(id)==true){
                recovery=null
                hidden.visibility=View.GONE
            }
        }
        surface.addView(hidden,F,F)
        drag(label,{room},scalable=true){label.performClick()}
        drag(surface,{room},scalable=true,picture=true){
            when{
                debugPage!=null->closeDebug()
                editing->editor(false)
                recovery?.manual==true->restartPreview()
                large->chrome(header?.visibility!=View.VISIBLE)
                else->toggleSize()
            }
        }
        body.addView(surface,F,F)
        body.addView(line,F,W)
        if(single){
            val entry=ctx.label("触控透传",13,ink,true).tap(accent,20){
                val view=touchEntry
                body.post{if(root===body && view?.isShown==true)guard{enterTouch()}}
            }
            touchEntry=entry
            body.addView(entry,FrameLayout.LayoutParams(ctx.dp(94),ctx.dp(40),Gravity.TOP or Gravity.END))
        }
        val editor=BeautyPanel(ctx,page,levels,{controls},{name},
            {preset,next->name=preset;controls=next;video.configure(next);refresh()},
            {prefs.saveLook(name,controls,levels)},{guard{editor(false)}})
        panel=editor
        editor.visibility=View.GONE
        editor.setBackgroundColor(ink)
        body.addView(editor,FrameLayout.LayoutParams(F,ctx.dp(BeautyPanel.HEIGHT),Gravity.BOTTOM))
        body.setOnKeyListener{_,code,event->
            if(!large || code!=KeyEvent.KEYCODE_BACK)false else {
                if(event.action==KeyEvent.ACTION_UP && !event.isCanceled)guard{back()}
                true
            }
        }
        refresh()
        val box=previewBox(if(forEditor)null else lastPreview)
        show(body,box)
        presentation()
        if(forEditor)editor(true,keepPreview=true)
    }

    private fun attach(surface:Surface){
        val video=film?:return
        if(sink!=null)disconnect()
        val target=video.prepareCapture(input,surface)
        sink=target
        video.captureHidden=!visible
        if(!pausedForPanel && !resizing)connectPreview(target)
    }
    private fun connectPreview(target:Surface){
        val video=film?:return
        connect(input,target)
        recovery?.attached(video.layerEpoch,SystemClock.uptimeMillis())
    }
    private fun restartPreview(attempt:PreviewRecovery=PreviewRecovery()){
        val video=film?:return
        if(!visible)return
        recovery=attempt
        cover?.apply{text="正在恢复预览…";visibility=View.VISIBLE}
        // Keep the same grant, VirtualDisplay, GL renderer and window. A
        // detached input may still have callbacks in flight from the old task.
        video.captureHidden=true
        if(sink!=null){
            disconnect()
            sink=null
            video.renewCapture()
        }
        // If there is no sink yet, the pending attach will bind the latest
        // input and arm the timeout, even after rapid app switches.
    }
    private fun previewBox(anchor:Box?):Box {
        if(large)return sharing.viewingArea(full,room)
        val area=room
        if(!editing && anchor!=null)return area.place(anchor.w,anchor.h,anchor.x,anchor.y)
        if(fixed){
            val width=min(area.w,ctx.dp(300))
            val height=(rail+(width.toFloat()*input.videoH/input.videoW).roundToInt())
                .coerceIn(minDockH,max(minDockH,min(area.h,ctx.dp(424))))
            return area.place(width,height,anchor?.x ?: (area.x+(area.w-width)/2),
                anchor?.y ?: (area.y+(area.h-height)/2))
        }
        val options=if(editing)ctx.dp(BeautyPanel.HEIGHT) else 0
        val maxH=max(1,area.h-rail-options)
        val minW=min(area.w,ctx.dp(if(editing)330 else 216))
        val fitW=if(editing)area.w else min(area.w,ctx.dp(260))
        val fitH=if(editing)maxH else min(maxH,(area.h*.54f).roundToInt())
        val scale=min(fitW.toFloat()/input.videoW,fitH.toFloat()/input.videoH)
        val w=(input.videoW*scale).roundToInt().coerceIn(minW,area.w)
        val h=rail+options+max(ctx.dp(70),(input.videoH*scale).roundToInt())
        return area.place(w,h,anchor?.x ?: (area.right-w-ctx.dp(6)),
            anchor?.y ?: (area.y+(area.h-h)/2))
    }

    private fun closeDebug(){
        debugPage?.let{(it.parent as? FrameLayout)?.removeView(it)}
        debugPage=null;chrome(true)
    }
    private fun back(){if(debugPage!=null)closeDebug() else if(editing)editor(false) else if(large)toggleSize()}
    private fun toggleSize(){
        roles.dismiss()
        if(editing)editor(false)
        if(!large)lastPreview=position
        large=!large
        updateWindow(framing.reset())
        fill=true
        // API 26–28 must not resize a live mirrored SurfaceView. Disconnect
        // and use a new fixed-size surface on the existing virtual display.
        if(fixed){preview();return}
        layoutPreview(force=true)
        presentation()
    }
    // As in the local player, only stacked dual panes are cropped at
    // base zoom. Restore the user's single-screen fill choice on exit.
    private val previewFill get()=large && fill && !editing && !controls.compare
    private fun updateFit(){
        fit?.apply{
            val reset=controls.compare
            val show=toolbar?.fit==true && (!reset || framing.canReset)
            visibility=if(show)View.VISIBLE else View.GONE
            val title=if(reset)"还原" else if(fill)"完整" else "铺满"
            if(text.toString()!=title)text=title
            contentDescription=if(reset)"还原对比画面" else if(fill)"显示完整画面" else "等比铺满"
        }
    }
    private fun chrome(show:Boolean){
        root?.removeCallbacks(hide)
        header?.visibility=if(!large || show)View.VISIBLE else View.GONE
        touchEntry?.visibility=if(show && large && controls.allowsPreviewTouch && !editing && debugPage==null)View.VISIBLE else View.GONE
        if(show && large && !editing)root?.postDelayed(hide,2500)
    }
    private fun presentation(){
        val container=root as? FrameLayout ?:return
        val video=film?:return
        val top=if(immersive)safeArea.y else 0
        val left=if(immersive)safeArea.x else 0
        val right=if(immersive)full.right-safeArea.right else 0
        container.setBackgroundColor(if(large)Color.BLACK else ink)
        val content=container.getChildAt(0)
        content.layoutParams=FrameLayout.LayoutParams(F,F).apply{topMargin=if(large)0 else rail}
        header?.apply{
            background=if(large)GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xbb000000.toInt(),Color.TRANSPARENT)) else ctx.shape(ink,15,plum)
            setPadding(left,top,right,if(large)ctx.dp(16) else 0)
        }
        touchEntry?.layoutParams=FrameLayout.LayoutParams(ctx.dp(94),ctx.dp(40),Gravity.TOP or Gravity.END).apply{
            topMargin=top+rail+ctx.dp(8)
            rightMargin=right+ctx.dp(12)
        }
        expand?.apply{
            glyph=if(large)"shrink" else "expand"
            contentDescription=if(large)"返回小窗" else if(single)"全屏" else "净屏"
        }
        video.fillScreen=previewFill
        position?.let{fitToolbar(it)}
        chrome(!large || editing)
        unregisterBack?.invoke();unregisterBack=null
        container.isFocusableInTouchMode=immersive
        if(!immersive){
            container.systemUiVisibility=View.SYSTEM_UI_FLAG_VISIBLE
            return
        }
        container.requestFocus()
        container.systemUiVisibility=View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        container.post{
            if(root!==container || !immersive || !container.isAttachedToWindow)return@post
            // Some vendors reserve control over system bars for activities.
            // Keep our own fullscreen playback usable in that case.
            runCatching{hideSystemBars(container)}
            if(Build.VERSION.SDK_INT>=33 && unregisterBack==null){
                val dispatcher=container.findOnBackInvokedDispatcher()?:return@post
                val callback=android.window.OnBackInvokedCallback{guard{back()}}
                dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback)
                unregisterBack={dispatcher.unregisterOnBackInvokedCallback(callback)}
            }
        }
    }
    private fun hideSystemBars(container:View){
        if(Build.VERSION.SDK_INT>=30)container.windowInsetsController?.apply{
            systemBarsBehavior=WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    }
    private fun layoutPreview(resume:Boolean=false,force:Boolean=false){
        val box=previewBox(if(editing)position else lastPreview)
        if(box==position && !resizing && !pausedForPanel && !resume && !force)return
        val current=root?:return
        val id=++revision
        resizing=true
        if(sink!=null)disconnect()
        move(box,force)
        current.postOnAnimation {
            current.postOnAnimation {
                if(revision==id && root===current)guard {
                    resizing=false
                    if(!pausedForPanel)sink?.let{connectPreview(it)}
                }
            }
        }
    }
    private fun dock()=safeArea.dock(input.region,ctx.dp(10),ctx.dp(210),minDockH)
    private fun editor(open:Boolean,keepPreview:Boolean=false){
        // A replacement surface for the panel must not overwrite the user's small window.
        if(open && !editing && !large && !keepPreview){
            lastPreview=position
            if(fixed && (position?.h?:0)<minDockH){preview(forEditor=true);return}
        }
        if(!open && editing)prefs.saveLook(name,controls,levels)
        if(open && large && !single && room.h<rail+ctx.dp(BeautyPanel.HEIGHT))toggleSize()
        val resume=pausedForPanel && !open
        editing=open
        val height=ctx.dp(BeautyPanel.HEIGHT)
        val bottom=if(immersive)full.bottom-safeArea.bottom else 0
        panel?.apply{
            layoutParams=FrameLayout.LayoutParams(F,height+bottom,Gravity.BOTTOM)
            setPadding(if(immersive)safeArea.x else 0,0,if(immersive)full.right-safeArea.right else 0,bottom)
            visibility=if(open)View.VISIBLE else View.GONE
        }
        film?.panelInset=if(open)height+bottom else 0
        film?.fillScreen=previewFill
        chrome(true)
        if(fixed && !large && !open && lastPreview!=null && position!=lastPreview){preview();return}
        if(fixed || large)return
        pausedForPanel=open && !single && room.h<rail+ctx.dp(BeautyPanel.HEIGHT+72)
        if(pausedForPanel){
            room=safeArea
            toast("空间不足，暂用当前画面调妆，点完成恢复实时预览")
        }else if(!open && !single){
            room=dock()?:run{closePreview();return}
        }
        layoutPreview(resume)
    }
    override fun refresh(){
        val video=film?:return
        if(touch!=null){
            if(!touchAllowed() || PreviewTouchService.connected==null)compact()
            return
        }
        val attempt=recovery
        if(attempt!=null && visible && !resizing && !pausedForPanel && sink!=null){
            when(attempt.check(SystemClock.uptimeMillis(),ctx.captureDelay(sharing),video.receivedCapture)){
                PreviewRecovery.Action.RECONNECT->restartPreview(attempt)
                PreviewRecovery.Action.SHOW_RETRY->cover?.text="画面尚未恢复，轻点重试"
                PreviewRecovery.Action.NONE->Unit
            }
        }
        status?.apply{
            val on=controls.on && controls.amount>0
            val title=when{
                !on->"原画"
                video.count>0->"✦ "+name
                else->name
            }
            val shown=if(toolbar?.narrow==true)if(on)"开" else "关" else title
            if(text.toString()!=shown)text=shown
            setTextColor(if(on && video.count>0)accent else dim)
        }
    }
    override fun resizeApp(w:Int,h:Int){
        if(!single)return
        sizeConfirmed=true
        if(input.width==w && input.height==h)return
        if(touch!=null)compact()
        val hadCrop=sharing.framed && canResume
        lastPreview=null
        input=source(w,h)
        updateWindow(framing.reset())
        if(hadCrop){
            canResume=false
            if(picker==null){
                compact()
                toast("共享应用尺寸已变化，请重新框选")
                return
            }
        }
        picker?.resize(input)
        sink?.let{attach(it)}
        if(film!=null)layoutPreview()
    }
    override fun visibility(shown:Boolean){
        if(!single)return
        if(visible==shown)return
        visible=shown
        if(!shown && touch!=null){compact();return}
        val video=film?:return
        if(shown){
            restartPreview()
        }else{
            // Keep draining the virtual display while hidden. Do not reveal
            // stale frames or run detection until a fresh input is attached.
            recovery=null
            cover?.apply{text="请返回共享的视频应用";visibility=View.VISIBLE}
            video.captureHidden=true
            video.flush()
        }
    }
    override fun rotate(){
        val next=displayBounds()
        if(next==full && available()==safeArea)return
        roles.dismiss()
        full=next
        safeArea=available()
        if(touch!=null)compact()
        lastPreview=null
        if(single && !sharing.framed && film!=null){
            room=safeArea
            layoutPreview()
            presentation()
            if(editing)editor(true)
        }else{
            if(sharing.framed){
                if(canResume || picker!=null)toast("屏幕布局已变化，请重新框选视频")
                canResume=false
                input=if(single)source(input.width,input.height) else source(full.w,full.h)
            }
            compact()
        }
    }
    private fun toast(msg:String)=Toast.makeText(ctx,msg,Toast.LENGTH_SHORT).show()
    private fun fitToolbar(box:Box){
        val line=header?:return
        val width=if(immersive)safeArea.w else box.w
        val spec=PreviewToolbar(width,large,ctx::dp)
        toolbar=spec
        expand?.visibility=if(spec.expand)View.VISIBLE else View.GONE
        debugButton?.visibility=if(spec.settings)View.VISIBLE else View.GONE
        for(i in 1 until line.childCount){
            val key=line.getChildAt(i)
            if(key===fit)continue
            val target=if(key is Symbol)spec.key else spec.beauty
            if(key.layoutParams.width!=target)key.layoutParams=key.layoutParams.apply{this.width=target}
        }
        updateFit()
        refresh()
    }

    // Android 8–9 cannot resize a live mirrored SurfaceView. Show a
    // non-touchable outline and swap the surface once, after pointer-up.
    private fun clearOutline(){
        outline?.let{wm.removeViewImmediate(it)}
        outline=null
    }
    private fun resizeWindow(box:Box){
        if(!fixed){
            // Only change the output window. The capture buffer, region
            // and GL input stay bound throughout the gesture.
            move(box)
            lastPreview=box
            return
        }
        val lp=params(box).apply{flags=flags or Params.FLAG_NOT_TOUCHABLE}
        val border=outline
        if(border==null){
            val view=View(ctx).apply{background=ctx.shape(0x20c3a7ff,10,accent)}
            wm.addView(view,lp)
            outline=view
        }else wm.updateViewLayout(border,lp)
    }
    private fun drag(view:View,bounds:()->Box,scalable:Boolean=false,picture:Boolean=false,click:()->Unit){
        val owner=film
        var initial:CaptureInput?=null
        fun ready()=owner!=null && film===owner && !large && !editing && debugPage==null && !resizing
        fun current()=ready() && initial===input
        fun size()=input.previewSize(view.width,view.height,owner?.panelInset?:0,controls.mode)
        fun comparing()=picture && owner!=null && film===owner && visible && controls.compare &&
            debugPage==null && recovery==null && !resizing
        val windowDrag=WindowDrag(ViewConfiguration.get(ctx).scaledTouchSlop,
            {position},bounds,
            {box->if(!large)guard{move(box)}},
            {box,pair->if(scalable && ready()){
                initial=input
                PreviewPinch(box,pair,room,rail,ctx.dp(184),ctx.dp(64))
            }else null},
            {box->if(current() && box.inside(room))guard{resizeWindow(box)}},
            {box->if(fixed)guard{
                clearOutline()
                if(box!=null && box!=position && current() && box.inside(room)){
                    view.post{if(current())guard{lastPreview=box;preview()}}
                }
            }},
            {x,y->
                if(large || !comparing())null
                else size().previewDrag(controls.mode,framing,x,y,ctx.dp(24).toFloat())?.let{drag->
                    val start=input
                    val mode=controls.mode
                    {px:Float,py:Float->
                        if(comparing() && !large && start===input && mode==controls.mode)updateWindow(drag(px,py))
                    }
                }
            },
            {guard(click)})
        if(!picture || owner==null){
            view.setOnTouchListener(windowDrag)
            return
        }
        val fullDrag=VideoGestures(view,::size,{framing},::updateWindow,
            {controls.mode==Comparison.AXIS},
            {if(large && comparing())guard(click)},
            {if(large && comparing())updateWindow(framing.reset())},
            {held->if(film===owner && controls.compare)owner.configure(controls.copy(original=held))})
        // Never send the tail of a gesture to a different recognizer.
        var handler:View.OnTouchListener=windowDrag
        view.setOnTouchListener{v,e->
            if(e.actionMasked==MotionEvent.ACTION_DOWN)handler=if(large && comparing())fullDrag else windowDrag
            handler.onTouch(v,e)
        }
    }
}
