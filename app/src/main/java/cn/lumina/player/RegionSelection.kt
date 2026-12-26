package cn.lumina.player

import kotlin.math.*

// All coordinates are local to the picker. A gesture edits a draft. Only the
// confirmation button may hand the last finished rectangle to the projection.
internal class RegionSelection(val bounds:Box,private val minimum:Int,private val reach:Int) {
    var box:Box?=null
        private set
    private var before:Box?=null
    private var base:Box?=null
    private var x0=0
    private var y0=0
    private var horizontal=0
    private var vertical=0
    private var span=0f
    var editing=false
        private set

    val ready get()=box!=null && !editing

    fun begin(x:Int,y:Int){
        before=box
        editing=true
        span=0f
        x0=x;y0=y
        // Keep a movable middle even on a minimum-size rectangle.
        fun edge(p:Int,start:Int,end:Int):Int {
            val size=minOf(reach,(end-start)/3)
            return when{
                p<=start+size -> -1
                p>=end-size -> 1
                else -> 0
            }
        }
        base=box?.takeIf{x in it.x-reach..it.right+reach && y in it.y-reach..it.bottom+reach}
        base?.let{
            horizontal=edge(x,it.x,it.right)
            vertical=edge(y,it.y,it.bottom)
        }
    }

    fun drag(x:Int,y:Int){
        if(!editing || span>0f)return
        val b=base
        val dx=x-x0;val dy=y-y0
        if(b==null){
            val left=min(x,x0).coerceIn(bounds.x,bounds.right)
            val top=min(y,y0).coerceIn(bounds.y,bounds.bottom)
            val right=max(x,x0).coerceIn(bounds.x,bounds.right)
            val bottom=max(y,y0).coerceIn(bounds.y,bounds.bottom)
            if(right-left>=minimum && bottom-top>=minimum || before==null)
                box=Box(left,top,right-left,bottom-top)
            else box=before
        }else if(horizontal==0 && vertical==0){
            box=bounds.place(b.w,b.h,b.x+dx,b.y+dy)
        }else{
            val left=if(horizontal<0)(b.x+dx).coerceIn(bounds.x,b.right-minimum) else b.x
            val top=if(vertical<0)(b.y+dy).coerceIn(bounds.y,b.bottom-minimum) else b.y
            val right=if(horizontal>0)(b.right+dx).coerceIn(b.x+minimum,bounds.right) else b.right
            val bottom=if(vertical>0)(b.bottom+dy).coerceIn(b.y+minimum,bounds.bottom) else b.bottom
            box=Box(left,top,right-left,bottom-top)
        }
    }

    fun pinch(x:Int,y:Int,distance:Float){
        if(!editing)return
        if(span==0f){
            val b=box?:return
            if(b.w<minimum || b.h<minimum || distance<=0f)return
            base=b;span=distance;x0=x;y0=y
            return
        }
        val b=base?:return
        val scale=(distance/span).coerceIn(max(minimum.toFloat()/b.w,minimum.toFloat()/b.h),
            min(bounds.w.toFloat()/b.w,bounds.h.toFloat()/b.h))
        box=bounds.place((b.w*scale).roundToInt(),(b.h*scale).roundToInt(),
            x+((b.x-x0)*scale).roundToInt(),y+((b.y-y0)*scale).roundToInt())
    }

    fun finish(cancelled:Boolean=false){
        if(!editing)return
        editing=false
        val b=box
        if(cancelled || b==null || b.w<minimum || b.h<minimum)box=before
    }
}
