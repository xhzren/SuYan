package cn.lumina.player

import android.view.MotionEvent
import android.view.View
import kotlin.math.*

// Keep the whole multi-touch sequence away from the single-tap/fullscreen
// action, even when Android changes the pointer indices or cancels a drag.
internal class WindowDrag(
    private val slop:Int,
    private val position:()->Box?,
    private val bounds:()->Box,
    private val move:(Box)->Unit,
    private val startPinch:(Box,FingerPair)->PreviewPinch?,
    private val resize:(Box)->Unit,
    private val finish:(Box?)->Unit,
    private val startContent:(Float,Float)->((Float,Float)->Unit)?,
    private val click:()->Unit
):View.OnTouchListener{
    private var downX=0f
    private var downY=0f
    private var original:Box?=null
    private var content:((Float,Float)->Unit)?=null
    private var moved=false
    private var multi=false
    private var pinch:PreviewPinch?=null
    private var target:Box?=null

    private fun pair(e:MotionEvent):FingerPair {
        val dx=e.getX(1)-e.x
        val dy=e.getY(1)-e.y
        return FingerPair(e.rawX+dx/2,e.rawY+dy/2,hypot(dx,dy))
    }
    private fun end(cancel:Boolean){
        if(pinch!=null)finish(if(cancel)null else target)
        pinch=null
        target=null
        content=null
        original=null
    }
    override fun onTouch(view:View,e:MotionEvent):Boolean{
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                downX=e.rawX;downY=e.rawY;original=position();moved=false;multi=false
                content=startContent(e.x,e.y)
            }
            MotionEvent.ACTION_POINTER_DOWN->{
                content=null
                if(!multi && e.pointerCount==2){
                    val pair=pair(e)
                    if(pair.span>slop)pinch=position()?.let{startPinch(it,pair)}
                }
                multi=true
            }
            MotionEvent.ACTION_MOVE->if(multi){
                if(e.pointerCount==2)pinch?.let{
                    val next=it.at(pair(e))
                    if(next!=target){target=next;resize(next)}
                }
            }else{
                val dx=e.rawX-downX;val dy=e.rawY-downY
                if(abs(dx)>slop || abs(dy)>slop)moved=true
                if(moved && content!=null)content?.invoke(e.x,e.y)
                else if(moved)original?.let{b->
                    move(bounds().place(b.w,b.h,b.x+dx.roundToInt(),b.y+dy.roundToInt()))
                }
            }
            MotionEvent.ACTION_POINTER_UP->end(false)
            MotionEvent.ACTION_UP->{
                if(original!=null && !multi){
                    // A fast swipe may end without an intermediate MOVE.
                    if(content!=null && (moved || abs(e.rawX-downX)>slop || abs(e.rawY-downY)>slop))
                        content?.invoke(e.x,e.y)
                    else if(!moved)click()
                }
                end(false)
            }
            MotionEvent.ACTION_CANCEL->end(true)
        }
        return true
    }
}
