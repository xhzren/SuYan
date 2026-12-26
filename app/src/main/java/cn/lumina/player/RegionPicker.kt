package cn.lumina.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.*

/** Visible only during explicit framing, over the screen or AppPicker's fitted video. */
internal class RegionPicker(ctx:Context,private val safe:Box,cancel:()->Unit,
                            selected:(Box)->Unit):FrameLayout(ctx) {
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG)
    private val minimum=ctx.dp(48)
    private val reach=ctx.dp(20)
    private var draft=RegionSelection(Box(0,0,0,0),minimum,reach)
    private var multiple=false
    private val origin=IntArray(2)
    private val bar=ctx.row().apply{
        background=ctx.shape(0xf51b1927.toInt(),30,0x24ffffff)
        setPadding(ctx.dp(6),ctx.dp(6),ctx.dp(6),ctx.dp(6))
        isClickable=true
        put(ctx.label("取消",15).apply{setHorizontallyScrolling(false)}.tap{cancel()},0,48,1f)
    }
    private val hint=bar.put(ctx.label("拖动框选视频",13,dim).apply{setHorizontallyScrolling(false)},0,48,2.25f)
    private val reset=bar.put(ctx.symbol("reset","重新框选",accent,21).tap{
        draft=RegionSelection(draft.bounds,minimum,reach)
        refresh()
    },48,48)
    private val confirm=bar.put(ctx.label("确认",15,ink,true).apply{setHorizontallyScrolling(false)}.tap(accent,24){
        val box=draft.box?:return@tap
        if(!draft.ready)return@tap
        getLocationOnScreen(origin)
        selected(box.copy(x=box.x+origin[0],y=box.y+origin[1]))
    },0,48,1.15f)

    init{
        setWillNotDraw(false)
        isMotionEventSplittingEnabled=false
        addView(bar,LayoutParams(min(ctx.dp(364),safe.w-ctx.dp(16)).coerceAtLeast(1),W))
        refresh()
    }

    fun limitTo(bounds:Box){
        if(draft.bounds==bounds)return
        draft=RegionSelection(bounds,minimum,reach)
        refresh()
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        super.onSizeChanged(w,h,oldw,oldh)
        if(draft.bounds.w==0 || draft.bounds==Box(0,0,oldw,oldh))limitTo(Box(0,0,w,h))
    }
    private fun refresh(){
        confirm.isEnabled=draft.ready
        confirm.alpha=if(draft.ready)1f else .4f
        reset.visibility=if(draft.ready)View.VISIBLE else View.GONE
        hint.text=if(draft.ready)"框内移动 · 拖边缩放" else "拖动框选视频"
        requestLayout()
        invalidate()
    }

    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        super.onLayout(changed,l,t,r,b)
        getLocationOnScreen(origin)
        val gap=context.dp(10)
        val left=(safe.x-origin[0]+(safe.w-bar.measuredWidth)/2).coerceIn(0,max(0,width-bar.measuredWidth))
        val top=max(0,safe.y-origin[1])+gap
        val bottom=min(height,safe.bottom-origin[1])-gap-bar.measuredHeight
        val box=draft.box
        // Move the actions only between gestures. If both edges are occupied,
        // inset the bar so the resize handles are still reachable.
        val y=when{
            box==null || box.bottom+reach<=bottom -> bottom
            box.y>=top+bar.measuredHeight+reach -> top
            else -> min(bottom,box.bottom-bar.measuredHeight-reach).coerceAtLeast(top)
        }.coerceIn(0,max(0,height-bar.measuredHeight))
        bar.layout(left,y,left+bar.measuredWidth,y+bar.measuredHeight)
    }

    override fun onTouchEvent(e:MotionEvent):Boolean {
        val x=e.x.roundToInt();val y=e.y.roundToInt()
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                multiple=false
                draft.begin(x,y)
            }
            MotionEvent.ACTION_POINTER_DOWN,MotionEvent.ACTION_MOVE->{
                if(e.pointerCount==2){
                    multiple=true
                    val x1=e.getX(1);val y1=e.getY(1)
                    draft.pinch(((e.x+x1)/2).roundToInt(),((e.y+y1)/2).roundToInt(),hypot(e.x-x1,e.y-y1))
                }else if(!multiple)draft.drag(x,y)
                invalidate()
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{
                val cancelled=e.actionMasked==MotionEvent.ACTION_CANCEL
                if(!multiple && !cancelled)draft.drag(x,y)
                val dragged=draft.box?.let{max(it.w,it.h)>context.dp(12)}==true
                draft.finish(cancelled)
                if(!cancelled && dragged && !draft.ready)
                    Toast.makeText(context,"选区太小，请重新拖动",Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
        return true
    }

    override fun onDraw(canvas:Canvas){
        val box=draft.box
        if(box==null || box.w<=0 || box.h<=0){canvas.drawColor(0x66000000);return}
        val l=box.x.toFloat();val r=box.right.toFloat()
        val t=box.y.toFloat();val b=box.bottom.toFloat()
        canvas.save()
        canvas.clipOutRect(l,t,r,b)
        canvas.drawColor(0x88000000.toInt())
        canvas.restore()
        val unit=resources.displayMetrics.density
        brush.style=Paint.Style.STROKE
        brush.color=0x80000000.toInt();brush.strokeWidth=4*unit
        canvas.drawRect(l,t,r,b,brush)
        brush.color=accent;brush.strokeWidth=2*unit
        canvas.drawRect(l,t,r,b,brush)
        if(draft.editing){
            brush.color=0x66ffffff;brush.strokeWidth=unit
            for(i in 1..2){
                val x=l+box.w*i/3f;val y=t+box.h*i/3f
                canvas.drawLine(x,t,x,b,brush);canvas.drawLine(l,y,r,y,brush)
            }
        }
        brush.style=Paint.Style.FILL
        for(i in 0..2)for(j in 0..2){
            if(i==1 && j==1)continue
            val x=l+box.w*i/2f;val y=t+box.h*j/2f
            val radius=if(i==1 || j==1)4*unit else 6*unit
            brush.color=plum;canvas.drawCircle(x,y,radius+unit,brush)
            brush.color=paper;canvas.drawCircle(x,y,radius,brush)
        }
    }
}
