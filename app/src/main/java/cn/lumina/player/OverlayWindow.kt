package cn.lumina.player

import android.content.Context
import android.graphics.*
import android.os.Build
import android.view.*
import android.view.WindowManager.LayoutParams as Params
import android.widget.*
import kotlin.math.*

@Suppress("DEPRECATION")
internal class OverlayWindow(
    private val ctx:Context,
    private val single:Boolean,
    private val connect:(CaptureInput,Surface)->Unit,
    private val disconnect:()->Unit,
    private val stop:()->Unit,
    private val guard:(()->Unit)->Unit
) {
    // Changing the bounds of a mirrored SurfaceView can hang the old
    // display compositor. Keep its size fixed and zoom in GL on API 26–28.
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
    private var input=CaptureInput(full.w,full.h)
    private var root:View?=null
    private var film:Film?=null
    private var sink:Surface?=null
    private var status:TextView?=null
    private var cover:TextView?=null
    private var panel:BeautyPanel?=null
    private var expand:Symbol?=null
    private var large=false
    private var editing=false
    private var pausedForPanel=false
    private var resizing=false
    private var revision=0
    private var visible=true
    private var position:Box?=null
    private var lastPreview:Box?=null
    private var canResume=false
    private val rail get()=ctx.dp(40)
    private val minDockH get()=if(fixed)rail+ctx.dp(BeautyPanel.HEIGHT) else ctx.dp(116)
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
        val flags=Params.FLAG_NOT_FOCUSABLE or Params.FLAG_LAYOUT_IN_SCREEN or
            (if(single)Params.FLAG_SECURE else 0)
        return Params(b.w,b.h,Params.TYPE_APPLICATION_OVERLAY,flags,PixelFormat.TRANSLUCENT).apply{
            gravity=Gravity.TOP or Gravity.LEFT
            x=b.x;y=b.y
            if(Build.VERSION.SDK_INT>=28)layoutInDisplayCutoutMode=Params.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if(Build.VERSION.SDK_INT>=30)setFitInsetsTypes(0)
        }
    }
    private fun show(v:View,b:Box){
        root=v
        position=b
        wm.addView(v,params(b))
    }
    private fun move(b:Box){
        val current=root?:return
        if(b==position)return
        position=b
        wm.updateViewLayout(current,params(b))
    }
    private fun detach(){
        if(sink!=null)disconnect()
        sink=null
        film?.dispose()
        film=null;status=null;cover=null;panel=null;expand=null
        root?.let{runCatching{wm.removeViewImmediate(it)}}
        root=null;position=null;editing=false
        pausedForPanel=false;resizing=false;revision++
    }
    fun close(){
        sink=null
        detach()
    }
    fun start(){
        if(single)preview() else compact()
    }
    private fun button(key:String,desc:String,action:()->Unit)=
        ctx.symbol(key,desc,paper,18).tap{guard(action)}

    private fun compact(){
        if(film!=null && !pausedForPanel)lastPreview=position
        detach()
        val area=available()
        val line=ctx.row().apply{
            background=ctx.shape(ink,22,plum)
            val handle=put(ctx.symbol("overlay","拖动悬浮条",accent,19),38,40)
            drag(handle,{available()}){}
            if(canResume || single)put(ctx.label("继续",13,accent,true).tap{guard{preview()}},52,40)
            if(!single)put(ctx.label("框选",14,ink,true).tap(accent,18){guard{pick()}},60,34)
            put(button("exit","结束共享",stop),40,40)
        }
        val width=ctx.dp(if(single)134 else if(canResume)194 else 144)
        show(line,area.place(width,ctx.dp(44),area.right-width-ctx.dp(8),area.y+area.h*2/3))
    }

    private fun pick(){
        detach()
        val picker=RegionPicker(ctx,{guard{compact()}}){absolute->
            guard{
                val dock=available().dock(absolute,ctx.dp(10),ctx.dp(210),minDockH)
                if(dock==null || !absolute.inside(full)){
                    toast(if(fixed)"请缩小选区，为预览和调妆面板留出空间" else "请缩小选区，给预览留出上、下或侧边的空间")
                }else{
                    room=dock
                    input=CaptureInput(full.w,full.h,absolute)
                    canResume=true;large=false;lastPreview=null
                    preview()
                }
            }
        }
        show(picker,full)
    }

    private fun preview(){
        detach()
        room=if(single)available() else dock() ?: run{
            canResume=false
            compact()
            return
        }
        val body=ctx.row(true).apply{background=ctx.shape(ink,15,plum)}
        val line=ctx.row()
        val label=ctx.label(name,13,accent,true)
        status=label
        label.contentDescription="拖动悬浮窗，点击切换原画"
        label.setOnClickListener {
            controls=controls.copy(on=!controls.on)
            film?.configure(controls)
            refresh()
        }
        drag(label,{room}){label.performClick()}
        line.put(label,0,40,1f)
        line.put(ctx.label("美颜",13,ink,true).tap(accent,14){
            guard{editor(!editing)}
        },48,30)
        expand=button(if(large)"shrink" else "expand",if(fixed)"放大或还原画面" else "切换预览大小"){
            large=!large
            layoutPreview()
        }.also{line.put(it,36,40)}
        line.put(button("minimize","收起并暂停取帧"){compact()},36,40)
        line.put(button("exit","结束共享",stop),36,40)
        body.put(line,F,40)
        val surface=FrameLayout(ctx).apply{setBackgroundColor(Color.BLACK)}
        lateinit var video:Film
        video=Film(ctx,{s->
            if(film===video)guard{attach(s)}
        },{toast(it)},{if(film===video){toast("无法初始化美颜画面");stop()}})
        film=video
        // Only single-app sharing permits overlap. If the user accidentally
        // shared the display instead, a secure preview cannot mirror itself.
        video.setSecure(single)
        video.strength=controls
        if(fixed && large)video.window=VideoWindow(1.5f)
        surface.addView(video,F,F)
        val hidden=ctx.label("请返回共享的视频应用",14,dim).apply{
            setBackgroundColor(ink)
            visibility=if(visible)View.GONE else View.VISIBLE
        }
        cover=hidden
        surface.addView(hidden,F,F)
        drag(surface,{room}){large=!large;layoutPreview()}
        body.put(surface,F,0,1f)
        val editor=BeautyPanel(ctx,page,levels,{controls},{name},
            {preset,next->name=preset;controls=next;video.configure(next);refresh()},
            {prefs.saveLook(name,controls,levels)},{guard{editor(false)}})
        panel=editor
        editor.visibility=View.GONE
        if(fixed){
            editor.setBackgroundColor(ink)
            surface.addView(editor,FrameLayout.LayoutParams(F,ctx.dp(BeautyPanel.HEIGHT),Gravity.BOTTOM))
        }else body.put(editor,F,BeautyPanel.HEIGHT)
        refresh()
        show(body,previewBox(lastPreview))
    }
    private fun attach(surface:Surface){
        val video=film?:return
        if(sink!=null)disconnect()
        val target=video.prepareCapture(input,surface)
        sink=target
        if(!pausedForPanel && !resizing)connect(input,target)
    }
    private fun previewBox(anchor:Box?):Box {
        val area=room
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
        val fitW=if(large || editing)area.w else min(area.w,ctx.dp(260))
        val fitH=if(large || editing)maxH else min(maxH,(area.h*.54f).roundToInt())
        val scale=min(fitW.toFloat()/input.videoW,fitH.toFloat()/input.videoH)
        val w=if(large)area.w else (input.videoW*scale).roundToInt().coerceIn(minW,area.w)
        val h=if(large)area.h else rail+options+max(ctx.dp(70),(input.videoH*scale).roundToInt())
        return area.place(w,h,anchor?.x ?: (area.right-w-ctx.dp(6)),
            anchor?.y ?: (area.y+(area.h-h)/2))
    }
    private fun layoutPreview(resume:Boolean=false){
        expand?.glyph=if(large)"shrink" else "expand"
        if(fixed){
            film?.window=if(large)VideoWindow(1.5f) else VideoWindow()
            return
        }
        val box=previewBox(position)
        if(box==position && !resizing && !pausedForPanel && !resume)return
        // Suspend the direct producer during resize, or while the editor
        // overlaps the movie. Resume only after the new window is in its dock.
        val current=root?:return
        val id=++revision
        resizing=true
        if(sink!=null)disconnect()
        move(box)
        current.postOnAnimation {
            current.postOnAnimation {
                if(revision==id && root===current)guard {
                    resizing=false
                    if(!pausedForPanel)sink?.let{connect(input,it)}
                }
            }
        }
    }
    private fun dock()=available().dock(input.region,ctx.dp(10),ctx.dp(210),minDockH)
    private fun editor(open:Boolean){
        if(!open && editing)prefs.saveLook(name,controls,levels)
        val resume=pausedForPanel && !open
        editing=open
        if(fixed){
            film?.panelInset=if(open)ctx.dp(BeautyPanel.HEIGHT) else 0
            panel?.visibility=if(open)View.VISIBLE else View.GONE
            return
        }
        pausedForPanel=open && !single && room.h<rail+ctx.dp(BeautyPanel.HEIGHT+72)
        if(pausedForPanel){
            // The remaining strip cannot fit both the panel and a video.
            // Suspend sampling before moving the controls over the source.
            room=available()
            toast("空间不足，暂用当前画面调妆，点完成恢复实时预览")
        }else if(!open && !single){
            val safe=dock()
            if(safe==null){canResume=false;compact();return}
            room=safe
        }
        panel?.visibility=if(open)View.VISIBLE else View.GONE
        layoutPreview(resume)
    }
    fun refresh(){
        val video=film?:return
        status?.apply{
            val on=controls.on && controls.amount>0
            val title=when{
                !on->"原画"
                video.count>0->"✦ "+name
                else->name
            }
            if(text.toString()!=title)text=title
            setTextColor(if(on && video.count>0)accent else dim)
        }
    }
    fun resizeApp(w:Int,h:Int){
        if(!single || (input.width==w && input.height==h))return
        input=CaptureInput(w,h)
        sink?.let{attach(it)}
        if(film!=null)layoutPreview()
    }
    fun visibility(shown:Boolean){
        if(!single)return
        visible=shown
        cover?.visibility=if(shown)View.GONE else View.VISIBLE
    }
    fun rotate(){
        val next=displayBounds()
        if(next==full && available()==safeArea)return
        full=next
        safeArea=available()
        lastPreview=null
        if(single && film!=null){
            room=safeArea
            layoutPreview()
        }else{
            if(!single){canResume=false;toast("屏幕布局已变化，请重新框选视频")}
            compact()
        }
    }
    private fun toast(msg:String)=Toast.makeText(ctx,msg,Toast.LENGTH_SHORT).show()
    private fun drag(view:View,bounds:()->Box,click:()->Unit){
        val slop=ViewConfiguration.get(ctx).scaledTouchSlop
        var downX=0f;var downY=0f;var moved=false
        var original:Box?=null
        view.setOnTouchListener{_,e->
            when(e.actionMasked){
                MotionEvent.ACTION_DOWN->{
                    downX=e.rawX;downY=e.rawY;original=position;moved=false
                }
                MotionEvent.ACTION_MOVE->{
                    val dx=e.rawX-downX;val dy=e.rawY-downY
                    if(abs(dx)>slop || abs(dy)>slop)moved=true
                    if(moved)original?.let{b->guard{
                        move(bounds().place(b.w,b.h,b.x+dx.roundToInt(),b.y+dy.roundToInt()))
                    }}
                }
                MotionEvent.ACTION_UP->if(!moved)guard(click)
                MotionEvent.ACTION_CANCEL->original=null
            }
            true
        }
    }
}

// The picker is attached only while explicitly selecting. Normal viewing
// uses a window exactly the size of the preview, leaving other apps touchable.
private class RegionPicker(ctx:Context,private val cancel:()->Unit,
                           private val selected:(Box)->Unit):View(ctx) {
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG)
    private val frame=RectF()
    private var startX=0f
    private var startY=0f
    private fun update(e:MotionEvent){
        val x=e.x.coerceIn(0f,width.toFloat())
        val y=e.y.coerceIn(0f,height.toFloat())
        frame.set(min(startX,x),min(startY,y),max(startX,x),max(startY,y))
        invalidate()
    }
    override fun onTouchEvent(e:MotionEvent):Boolean {
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{startX=e.x;startY=e.y;update(e)}
            MotionEvent.ACTION_MOVE->update(e)
            MotionEvent.ACTION_UP->{
                update(e)
                val origin=IntArray(2)
                getLocationOnScreen(origin)
                if(frame.width()<context.dp(48) || frame.height()<context.dp(48)){
                    if(frame.width()<context.dp(12) && frame.height()<context.dp(12))cancel()
                    else Toast.makeText(context,"选区太小，请重新拖动",Toast.LENGTH_SHORT).show()
                }else selected(Box(origin[0]+frame.left.roundToInt(),origin[1]+frame.top.roundToInt(),
                    frame.width().roundToInt(),frame.height().roundToInt()))
            }
            MotionEvent.ACTION_CANCEL->cancel()
        }
        return true
    }
    override fun onDraw(canvas:Canvas){
        canvas.save()
        canvas.clipOutRect(frame)
        canvas.drawColor(0x60000000)
        canvas.restore()
        brush.color=accent;brush.style=Paint.Style.STROKE;brush.strokeWidth=context.dp(2).toFloat()
        canvas.drawRect(frame,brush)
        val cx=width*.5f
        val y=context.dp(66).toFloat()
        val r=min(cx-4,context.dp(144).toFloat())
        brush.style=Paint.Style.FILL;brush.color=ink
        canvas.drawRoundRect(cx-r,y-context.dp(22),cx+r,y+context.dp(22),30f,30f,brush)
        brush.textAlign=Paint.Align.CENTER;brush.textSize=context.dp(14).toFloat();brush.color=paper
        canvas.drawText("拖动框选视频，轻点取消",cx,y+context.dp(5),brush)
    }
}
