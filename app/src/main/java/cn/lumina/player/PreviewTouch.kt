package cn.lumina.player

import kotlin.math.abs

internal data class TouchPoint(val x:Float,val y:Float)

internal fun Box.containsTouch(x:Float,y:Float)=x>=this.x && x<right && y>=this.y && y<bottom

// MediaProjection supplies the app size, never an arbitrary window position.
// Derive the origin only when it is unique. A crop is in app pixels, not in
// the downsampled VirtualDisplay or the renderer's texture coordinates.
internal fun Sharing.touchTarget(display:Box,safe:Box,input:CaptureInput):Box? {
    if(this!=Sharing.APP && this!=Sharing.APP_REGION)return null
    val task=taskBounds(display,safe,input.width,input.height)?:return null
    val r=input.region
    return Box(task.x+r.x,task.y+r.y,r.w,r.h)
}

internal class PreviewTouchMap(private val source:Box,private val crop:Crop,private val safe:Box){
    // Ignore subpixel UV differences caused by rounding the render dimensions.
    val direct=source.x==crop.left && source.y==crop.top &&
        source.w==crop.width && source.h==crop.height &&
        abs(crop.u*source.w)<.5f && abs(crop.v*source.h)<.5f &&
        abs((1f-crop.u-crop.du)*source.w)<.5f && abs((1f-crop.v-crop.dv)*source.h)<.5f

    fun point(x:Float,y:Float):TouchPoint? {
        if(x<crop.left || y<crop.top || x>=crop.left+crop.width || y>=crop.top+crop.height)return null
        val sx=source.x+crop.sourceX(x)*source.w
        val sy=source.y+crop.sourceY(y)*source.h
        if(!source.containsTouch(sx,sy) || !safe.containsTouch(sx,sy))return null
        return TouchPoint(sx,sy)
    }
}

internal data class TouchStroke(val points:List<TouchPoint>,val duration:Long)

// One complete user stroke at a time. Never salvage an invalid drag as a tap.
internal class PreviewStroke(private val map:PreviewTouchMap){
    private var start=0L
    private var points:ArrayList<TouchPoint>?=null
    fun cancel(){points=null}
    fun down(x:Float,y:Float,time:Long){
        start=time
        points=map.point(x,y)?.let{arrayListOf(it)}
    }
    fun move(x:Float,y:Float){
        val path=points?:return
        val next=map.point(x,y)
        if(next==null || path.size>=1024){cancel();return}
        if(path.last()!=next)path.add(next)
    }
    fun up(x:Float,y:Float,time:Long):TouchStroke? {
        move(x,y)
        val path=points?:return null
        cancel()
        val elapsed=time-start
        if(elapsed !in 0L..5000L)return null
        return TouchStroke(path,elapsed.coerceIn(32L,1500L))
    }
}
