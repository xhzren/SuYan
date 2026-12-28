package cn.lumina.player

import android.view.*
import kotlin.math.*

// One recognizer owns a complete pointer stream, including the transition
// from pinch to a one-finger pan. A second pointer always cancels comparison.
internal class VideoGestures(
    private val view:View,
    private val size:()->VideoSizePx,
    private val state:()->VideoWindow,
    private val change:(VideoWindow)->Unit,
    private val comparing:()->Boolean,
    private val single:()->Unit,
    private val double:()->Unit,
    private val original:(Boolean)->Unit
):View.OnTouchListener {
    private val slop=ViewConfiguration.get(view.context).scaledTouchSlop
    private val hit=view.context.dp(24).toFloat()
    private var lastX=0f
    private var lastY=0f
    private var span=0f
    private var offset=0f
    private var divider=false
    private var moving=false
    private var tapping=false
    private var held=false
    private val taps=GestureDetector(view.context,object:GestureDetector.SimpleOnGestureListener(){
        override fun onDown(e:MotionEvent)=true
        override fun onSingleTapConfirmed(e:MotionEvent):Boolean {
            if(view.isAttachedToWindow)single()
            return true
        }
        override fun onDoubleTap(e:MotionEvent)=true
        override fun onDoubleTapEvent(e:MotionEvent):Boolean {
            if(e.actionMasked==MotionEvent.ACTION_UP && view.isAttachedToWindow)double()
            return true
        }
        override fun onLongPress(e:MotionEvent){
            if(tapping && !divider && view.isAttachedToWindow){
                held=true;original(true)
            }
        }
    })

    private fun cancelTaps(e:MotionEvent){
        if(tapping){
            tapping=false
            val cancel=MotionEvent.obtain(e)
            cancel.action=MotionEvent.ACTION_CANCEL
            taps.onTouchEvent(cancel);cancel.recycle()
        }
        if(held){held=false;original(false)}
    }

    private fun pinch(e:MotionEvent,skip:Int=-1,apply:Boolean=false){
        val i=if(skip==0)1 else 0
        val j=if(skip==0 || skip==1)2 else 1
        val x=(e.getX(i)+e.getX(j))*.5f
        val y=(e.getY(i)+e.getY(j))*.5f
        val distance=hypot(e.getX(i)-e.getX(j),e.getY(i)-e.getY(j))
        if(apply && span>=slop && distance>0f){
            change(size().move(state(),distance/span,lastX,lastY,x,y))
        }
        span=distance;lastX=x;lastY=y
    }

    private fun drag(e:MotionEvent){
        if(e.x==lastX && e.y==lastY)return
        val frame=size()
        val current=state()
        if(divider && frame.valid && comparing()){
            val crop=frame.crop(current)
            val x=if(e.x<=crop.left || e.x>=crop.left+crop.width)e.x else e.x-offset
            change(current.copy(split=crop.fraction(x)))
        }else if(current.enlarged || frame.stacked){
            change(frame.move(current,1f,lastX,lastY,e.x,e.y))
        }
        lastX=e.x;lastY=e.y
    }

    override fun onTouch(v:View,e:MotionEvent):Boolean {
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                lastX=e.x;lastY=e.y;moving=false;tapping=true
                val frame=size()
                val crop=if(frame.valid)frame.crop(state()) else null
                divider=comparing() && crop!=null && crop.nearLine(e.x,e.y,hit)
                offset=if(divider)e.x-crop!!.line else 0f
                taps.onTouchEvent(e)
            }
            MotionEvent.ACTION_POINTER_DOWN->{
                cancelTaps(e);divider=false;moving=true;pinch(e)
            }
            MotionEvent.ACTION_POINTER_UP->{
                if(e.pointerCount>2)pinch(e,e.actionIndex)
                else {
                    val left=1-e.actionIndex
                    lastX=e.getX(left);lastY=e.getY(left)
                }
            }
            MotionEvent.ACTION_MOVE->{
                if(e.pointerCount>=2){pinch(e,apply=true);return true}
                if(!moving && hypot(e.x-lastX,e.y-lastY)>slop && !held){
                    moving=true;cancelTaps(e)
                }
                if(moving)drag(e) else if(tapping)taps.onTouchEvent(e)
            }
            MotionEvent.ACTION_UP->{
                // Android may coalesce the final MOVE into UP. Use the release
                // position for fast sweeps, including the two screen edges.
                if(moving)drag(e)
                if(tapping)taps.onTouchEvent(e)
                tapping=false
                if(held){held=false;original(false)}
                if(state().zoom in 1f..1.015f && state().enlarged)change(state().reset())
            }
            MotionEvent.ACTION_CANCEL->cancelTaps(e)
        }
        return true
    }
}
