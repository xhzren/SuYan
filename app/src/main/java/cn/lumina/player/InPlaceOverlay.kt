package cn.lumina.player

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.view.*
import android.view.WindowManager.LayoutParams as Params
import android.widget.*
import kotlin.math.*

/** Two independent windows. Only the small control receives touch. This mode
 * requires user-selected task projection and never mirrors the whole display. */
internal class InPlaceOverlay(
    private val ctx:Context,
    private val sharing:Sharing,
    private val connect:(CaptureInput,Surface)->Unit,
    private val disconnect:()->Unit,
    private val stop:()->Unit,
    private val guard:(()->Unit)->Unit
):OverlaySession {
    private val wm=ctx.getSystemService(WindowManager::class.java)
    private val opacity=layerOpacity(ctx.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch)
    private val prefs=ctx.getSharedPreferences("floating-looks",Context.MODE_PRIVATE)
    private val saved=if(prefs.contains("preset"))prefs.all else ctx.getSharedPreferences("looks",Context.MODE_PRIVATE).all
    private val restored=Look.restore(saved)
    private var style=restored.first
    private var controls=Controls(restored.second,amount=(saved["amount"] as? Int ?: 100).coerceIn(1,100))
    private val levels=MakeupLevels(saved)
    private val ball=ctx.symbol("beauty","轻触开关美颜，长按设置",ink,24)
    private val d=ctx.dp(46)
    private var enabled=true
    private var visible=true
    private var closed=false
    private var connected=false
    private var menu:View?=null
    private var surface:Surface?=null
    private var ready=false
    private var sampling:TextView?=null
    private var resolution:TextView?=null
    private var full=screen()
    private var safe=usable()
    private var task:Box?=full
    private var input=CaptureInput(full.w,full.h,highResolution=true)
    private var anchor=safe.place(d,d,safe.right-d-ctx.dp(9),safe.y+safe.h*2/3)
    private val film=Film(ctx,::attach,::toast,stop,inPlace=true,
        priority=sharing==Sharing.ROOT_PRIORITY)

    private fun screen():Box {
        val r=wm.maximumWindowMetrics.bounds
        return Box(0,0,r.width(),r.height())
    }
    private fun usable():Box {
        val i=wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        return Box(i.left,i.top,full.w-i.left-i.right,full.h-i.top-i.bottom)
    }
    private fun params(b:Box,layer:Boolean=false):Params {
        val flags=Params.FLAG_NOT_FOCUSABLE or Params.FLAG_LAYOUT_IN_SCREEN or
            Params.FLAG_HARDWARE_ACCELERATED or Params.FLAG_SECURE or
            (if(layer)Params.FLAG_NOT_TOUCHABLE else 0)
        return Params(b.w,b.h,Params.TYPE_APPLICATION_OVERLAY,flags,PixelFormat.TRANSLUCENT).apply{
            gravity=Gravity.TOP or Gravity.LEFT
            x=b.x;y=b.y
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode=Params.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            if(layer)alpha=if(connected && visible && task!=null && ready)opacity else 0f
        }
    }
    private fun toast(text:String){
        if(!closed)Toast.makeText(ctx,text,Toast.LENGTH_SHORT).show()
    }
    override fun start(){
        require(sharing.inPlace && opacity>0)
        film.setSecure(true)
        film.strength=controls
        film.onLayerReady={epoch->guard{
            if(connected && visible && task!=null && epoch==film.layerEpoch && !ready){
                ready=true
                wm.updateViewLayout(film,params(task?:full,true))
            }
        }}
        wm.addView(film,params(full,true))
        ball.setOnClickListener{guard{
            dismiss()
            enabled=!enabled
            sync()
        }}
        ball.setOnLongClickListener{guard{if(menu!=null)dismiss() else options()};true}
        drag()
        wm.addView(ball,params(anchor))
        refresh()
        toast("轻点悬浮球开关美颜，长按换风格或结束共享")
    }
    private fun attach(s:Surface){
        guard{
            surface=s
            sync(force=true)
        }
    }
    // Detach on explicit pause. Keep the virtual display alive during task
    // switches so Android can still report a new visibility or size. While
    // hidden, drain only, do not read pixels or run the detector.
    private fun sync(force:Boolean=false){
        val dst=surface
        val want=enabled && dst!=null
        val suspended=!want || !visible || task==null
        if(force || want!=connected || suspended!=film.layerSuspended){
            film.layerSuspended=suspended
            if(connected)disconnect()
            connected=false;ready=false
            wm.updateViewLayout(film,params(task?:full,true))
            if(want){
                val sink=film.prepareCapture(input,dst!!)
                connected=true
                connect(input,sink)
            }else film.flush()
        }
        refresh()
    }
    override fun resizeApp(w:Int,h:Int){
        val b=taskBounds(full,safe,w,h)
        if(b==task && w==input.width && h==input.height)return
        if(b==null && task!=null)toast("请将共享应用切到全屏，已暂停原位美颜")
        task=b
        input=CaptureInput(w,h,highResolution=true)
        sync(force=true)
    }
    override fun visibility(shown:Boolean){
        visible=shown
        sync()
    }
    override fun rotate(){
        val next=screen()
        if(next==full && usable()==safe)return
        dismiss()
        full=next;safe=usable()
        anchor=safe.place(d,d,anchor.x,anchor.y)
        wm.updateViewLayout(ball,params(anchor))
        task=taskBounds(full,safe,input.width,input.height)
        sync(force=true)
    }
    private var state=-1
    override fun refresh(){
        resolution?.text="${input.bufferW} × ${input.bufferH}"
        sampling?.text=if(film.layerSuspended)"采样已暂停" else
            film.sampleRate.fps(android.os.SystemClock.uptimeMillis())?.let{"采样 $it 帧/秒"}?:"等待采样"
        val next=when{
            !enabled->0
            !connected || film.layerSuspended->1
            film.count>0->3
            else->2
        }
        if(next==state)return
        state=next
        ball.tint=if(next>=2)ink else paper
        ball.background=ctx.shape(when(next){3->pop;2->accent;else->0xcc251f37.toInt()},24,plum)
        val title=when(next){0->"已关闭";1->"等待共享应用";2->"已开启";else->"正在美颜"}
        ball.contentDescription="原位美颜$title，轻点开关，长按设置"
    }
    private fun drag(){
        val slop=ViewConfiguration.get(ctx).scaledTouchSlop
        var x=0f;var y=0f;var moving=false
        var origin=anchor
        ball.setOnTouchListener{v,e->
            when(e.actionMasked){
                MotionEvent.ACTION_DOWN->{x=e.rawX;y=e.rawY;moving=false;origin=anchor}
                MotionEvent.ACTION_MOVE->{
                    val dx=e.rawX-x;val dy=e.rawY-y
                    if(!moving && hypot(dx,dy)>slop){
                        v.cancelLongPress();v.isPressed=false;moving=true
                        dismiss()
                    }
                    if(moving)guard{
                        anchor=safe.place(d,d,origin.x+dx.roundToInt(),origin.y+dy.roundToInt())
                        wm.updateViewLayout(ball,params(anchor))
                    }
                }
            }
            moving
        }
    }
    private fun dismiss(){
        menu?.let{wm.removeViewImmediate(it)}
        menu=null;sampling=null;resolution=null
    }
    private fun options(){
        val line=ctx.row(true)
        fun option(title:String,fn:()->Unit){
            line.put(ctx.label(title,14,paper,true).tap{guard{dismiss();fn()}},F,45)
        }
        resolution=line.put(ctx.label("",13,accent,true),F,30)
        sampling=line.put(ctx.label("",12,dim),F,24)
        refresh()
        option("结束共享",stop)
        for((key,look) in Look.looks){
            option(if(key==style)"✓  $key" else key){
                style=key
                controls=Controls(look)
                prefs.saveLook(style,controls,levels)
                film.configure(controls)
                enabled=true
                sync()
            }
        }
        option("收起"){}
        val list=ScrollView(ctx).apply{
            background=ctx.shape(ink,18,plum)
            addView(line,F,W)
        }
        val width=ctx.dp(144)
        val height=ctx.dp(54+(line.childCount-2)*45)
        val left=if(anchor.x>safe.x+safe.w/2)anchor.x-width-ctx.dp(6) else anchor.right+ctx.dp(6)
        val b=safe.place(width,height,left,anchor.y-height/2+d/2)
        wm.addView(list,params(b))
        menu=list
    }
    override fun close(){
        closed=true
        film.onLayerReady=null
        film.dispose()
        listOfNotNull(menu,ball,film).forEach{v->runCatching{wm.removeViewImmediate(v)}}
    }
}
