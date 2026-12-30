package cn.lumina.player

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Region
import android.view.*
import android.view.WindowManager.LayoutParams as Params
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

// Bound only by Android. No event subscription, node access or background
// gesture queue. An explicit fullscreen action owns the one active window.
class PreviewTouchService:AccessibilityService(){
    companion object {
        internal var connected:PreviewTouchService?=null
            private set
    }
    internal var interrupted:(()->Unit)?=null
    override fun onServiceConnected(){connected=this}
    override fun onAccessibilityEvent(event:AccessibilityEvent?)=Unit
    override fun onInterrupt(){interrupted?.invoke()}
    private fun disconnect(){
        if(connected===this)connected=null
        onInterrupt()
        interrupted=null
    }
    override fun onUnbind(intent:Intent?):Boolean{
        disconnect()
        return super.onUnbind(intent)
    }
    override fun onDestroy(){
        disconnect()
        super.onDestroy()
    }
}

// Created only for a live projection, with no XML constructor. The raw
// gesture surface has no location-independent click action. Back belongs
// to this window, even while Android routes touches to the video app.
@TargetApi(34)
@SuppressLint("ViewConstructor","ClickableViewAccessibility")
internal class PreviewTouchLayer(
    private val service:PreviewTouchService,
    private val screen:Box,
    private val safe:Box,
    private val source:Box,
    private val valid:()->Boolean,
    private val exit:(String?)->Unit
):FrameLayout(service){
    private val wm=service.getSystemService(WindowManager::class.java)
    private val back=OnBackInvokedCallback{leave()}
    private var dispatcher:OnBackInvokedDispatcher?=null
    private var leaving=false
    private var content:Crop?=null
    private var stroke:PreviewStroke?=null
    private var closed=false
    private var sending=false
    private val timeout=Runnable{fail()}
    private val stop=Runnable{if(!closed)exit(null)}
    private fun fail(){if(!closed)exit("触控已停止，请确认共享应用和无障碍授权")}
    private fun current()=!closed && !leaving && isAttachedToWindow && PreviewTouchService.connected===service && valid()

    init{
        setBackgroundColor(android.graphics.Color.BLACK)
        isFocusableInTouchMode=true
        isMotionEventSplittingEnabled=false
    }

    private fun leave(){
        if(closed || leaving)return
        leaving=true
        stroke?.cancel()
        removeCallbacks(timeout)
        // Finish dispatch before replacing this window with the control bar.
        post(stop)
    }

    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        requestFocus()
        dispatcher=findOnBackInvokedDispatcher()?.also{
            it.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,back)
        }
    }

    override fun onDetachedFromWindow(){
        dispatcher?.unregisterOnBackInvokedCallback(back)
        dispatcher=null
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event:KeyEvent):Boolean{
        if(event.keyCode!=KeyEvent.KEYCODE_BACK)return super.dispatchKeyEvent(event)
        if(event.action==KeyEvent.ACTION_UP && !event.isCanceled)leave()
        return true
    }

    fun show(video:View,protection:Int){
        addView(video,F,F)
        // Focus handles system Back only in this window. NOT_TOUCH_MODAL
        // keeps the original app interactive outside our touchable region.
        val flags=Params.FLAG_LAYOUT_IN_SCREEN or Params.FLAG_ALT_FOCUSABLE_IM or
            Params.FLAG_NOT_TOUCH_MODAL or Params.FLAG_HARDWARE_ACCELERATED or
            Params.FLAG_KEEP_SCREEN_ON or protection
        val spec=Params(screen.w,screen.h,Params.TYPE_ACCESSIBILITY_OVERLAY,flags,PixelFormat.TRANSLUCENT).apply{
            gravity=Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode=Params.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
        }
        wm.addView(this,spec)
        service.interrupted={fail()}
        postDelayed(timeout,8000)
    }

    fun close(){
        closed=true
        service.interrupted=null
        removeCallbacks(timeout)
        removeCallbacks(stop)
        stroke?.cancel()
        // The system may already have removed the token on service unbind.
        runCatching{wm.removeViewImmediate(this)}
    }

    fun ready(crop:Crop){
        removeCallbacks(timeout)
        val origin=IntArray(2)
        getLocationOnScreen(origin)
        if(!current() || width!=screen.w || height!=screen.h || origin[0]!=0 || origin[1]!=0){
            fail()
            return
        }
        content=crop
        val map=PreviewTouchMap(source,crop,safe)
        stroke=if(map.direct)null else PreviewStroke(map)
        region()
    }

    // Keep the image opaque. Only change input routing. For an aligned view
    // Android delivers the original pointer stream, including multi-touch.
    // For a scaled view Android selects the recipient on ACTION_DOWN and
    // retains it to ACTION_UP, so only the mapped start needs to be excluded.
    private fun region(start:TouchPoint?=null):Boolean {
        if(closed)return false
        val r=Region(0,0,screen.w,screen.h)
        if(stroke==null){
            val c=content?:return false
            r.op(c.left,c.top,c.left+c.width,c.top+c.height,Region.Op.DIFFERENCE)
        }else if(start!=null){
            val x=start.x.toInt()
            val y=start.y.toInt()
            r.op(x-2,y-2,x+3,y+3,Region.Op.DIFFERENCE)
        }
        return runCatching{checkNotNull(rootSurfaceControl).setTouchableRegion(r)}.isSuccess.also{
            if(!it)post{fail()}
        }
    }

    override fun onTouchEvent(event:MotionEvent):Boolean {
        val path=stroke?:return true
        if(sending || event.pointerCount!=1 || event.getToolType(0)!=MotionEvent.TOOL_TYPE_FINGER ||
            event.flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED!=0){
            path.cancel()
            return true
        }
        when(event.actionMasked){
            MotionEvent.ACTION_DOWN->path.down(event.x,event.y,event.eventTime)
            MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP->{
                for(i in 0 until event.historySize)path.move(event.getHistoricalX(i),event.getHistoricalY(i))
                if(event.actionMasked==MotionEvent.ACTION_UP)
                    path.up(event.x,event.y,event.eventTime)?.let{send(it)}
                else path.move(event.x,event.y)
            }
            else->path.cancel()
        }
        return true
    }

    private fun send(gesture:TouchStroke){
        if(leaving)return
        if(!current()){post{fail()};return}
        val first=gesture.points.first()
        if(!region(first))return
        sending=true
        // Apply the input region in a traversal before dispatch. An event
        // delivered back to this window during dispatch is always consumed.
        postOnAnimation{postOnAnimation{
            if(!closed && !leaving)dispatch(gesture)
        }}
        postDelayed(timeout,8000)
    }
    private fun dispatch(gesture:TouchStroke){
        if(!current()){fail();return}
        val accepted=runCatching{
            val path=Path()
            gesture.points.forEachIndexed{i,p->if(i==0)path.moveTo(p.x,p.y) else path.lineTo(p.x,p.y)}
            val description=GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path,0,gesture.duration)).build()
            service.dispatchGesture(description,object:AccessibilityService.GestureResultCallback(){
                override fun onCompleted(description:GestureDescription?)=finish()
                override fun onCancelled(description:GestureDescription?)=finish()
            },null)
        }.getOrDefault(false)
        // Do not charge the two input-region traversals or a slow binder
        // call against the time Android has to complete the gesture.
        removeCallbacks(timeout)
        if(accepted)postDelayed(timeout,gesture.duration+6000) else fail()
    }
    private fun finish(){
        if(closed || leaving)return
        removeCallbacks(timeout)
        region()
        sending=false
    }
}
