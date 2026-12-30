package cn.lumina.player

import kotlin.math.*

// Device pixels, top left origin. Keep the preview and all its controls outside
// the captured rectangle when the projection includes our own windows.
internal data class Box(val x:Int,val y:Int,val w:Int,val h:Int) {
    val right get()=x+w
    val bottom get()=y+h
    fun inside(other:Box)=w>0 && h>0 && x>=other.x && y>=other.y &&
        right<=other.right && bottom<=other.bottom
    fun overlaps(other:Box)=x<other.right && right>other.x && y<other.bottom && bottom>other.y
    fun place(width:Int,height:Int,left:Int,top:Int):Box {
        val a=width.coerceIn(1,w)
        val b=height.coerceIn(1,h)
        return Box(left.coerceIn(x,right-a),top.coerceIn(y,bottom-b),a,b)
    }
    fun dock(source:Box,gap:Int,minWidth:Int,minHeight:Int):Box? {
        // A full-bleed movie can extend under the status bar. Only the
        // controls must stay inside the safe area.
        if(source.w<=0 || source.h<=0 || !overlaps(source))return null
        val below=source.bottom+gap
        val after=source.right+gap
        return listOf(Box(x,below,w,bottom-below), Box(x,y,w,source.y-gap-y),
            Box(after,y,right-after,h), Box(x,y,source.x-gap-x,h))
            .filter{it.w>=minWidth && it.h>=minHeight}
            .maxByOrNull { min(it.w.toFloat()/source.w,(it.h-minHeight/3).toFloat()/source.h) }
    }
}

// The VirtualDisplay buffer always has the aspect of the entire projected
// content. The selected region is sampled in DECODE before face detection.
internal data class CaptureInput(val width:Int,val height:Int,
                                 val region:Box=Box(0,0,width,height),
                                 val legacy:Boolean=false,
                                 val fullApp:Boolean=false) {
    init {
        require(region.inside(Box(0,0,width,height)))
        if(fullApp)require(!legacy && region==Box(0,0,width,height))
    }
    // The Android 8/9 CPU reader holds three extra copies. GPU projections
    // retain source pixels, independently of the current preview window.
    private val ratio=if(legacy)min(1f,1440f/max(width,height)) else 1f
    val bufferW=max(1,(width*ratio).roundToInt())
    val bufferH=max(1,(height*ratio).roundToInt())
    val videoW=max(1,(region.w*ratio).roundToInt())
    val videoH=max(1,(region.h*ratio).roundToInt())
    val u=region.x.toFloat()/width
    val v=region.y.toFloat()/height
    val du=region.w.toFloat()/width
    val dv=region.h.toFloat()/height
}

// Only decoded movies and photo trials have the local processing limit.
internal fun renderScale(width:Int,height:Int,projection:Boolean):Float =
    if(projection)1f else min(1f,1920f/max(width,height))

// RGBA row stride may include device-specific padding. Round the crop origin
// separately and keep the last row/column inside the scaled buffer.
internal fun CaptureInput.copyRows(src:java.nio.ByteBuffer,stride:Int,dst:java.nio.ByteBuffer){
    val left=(u*bufferW).roundToInt().coerceIn(0,bufferW-videoW)
    val top=(v*bufferH).roundToInt().coerceIn(0,bufferH-videoH)
    val offset=src.position()+top*stride+left*4
    val width=videoW*4
    require(stride>=bufferW*4 && offset+(videoH-1)*stride+width<=src.limit())
    dst.clear()
    for(row in 0 until videoH){
        val start=offset+row*stride
        src.limit(start+width)
        src.position(start)
        dst.put(src)
    }
    dst.flip()
}

// App-only sharing has its own pixel space. Never assume the app starts
// below a particular status bar or occupies the entire physical screen.
internal fun CaptureInput.fittedIn(bounds:Box):Box {
    val fit=VideoWindow().fit(bounds.w,bounds.h,width,height)
    return Box(bounds.x+fit.left,bounds.y+fit.top,fit.width,fit.height)
}

internal fun CaptureInput.selection(frame:Box,drag:Box):Box? {
    if(frame.w<=0 || frame.h<=0 || drag.w<=0 || drag.h<=0 || !frame.overlaps(drag))return null
    fun x(edge:Int)=((edge-frame.x).coerceIn(0,frame.w).toDouble()*width/frame.w).roundToInt()
    fun y(edge:Int)=((edge-frame.y).coerceIn(0,frame.h).toDouble()*height/frame.h).roundToInt()
    val left=x(drag.x);val top=y(drag.y)
    return Box(left,top,x(drag.right)-left,y(drag.bottom)-top).takeIf{it.w>0 && it.h>0}
}

internal enum class Sharing(val appOnly:Boolean,val framed:Boolean) {
    APP(true,false), APP_REGION(true,true), SCREEN_REGION(false,true),
    IN_PLACE(true,false), ROOT_PRIORITY(true,false);

    val inPlace get()=this==IN_PLACE || this==ROOT_PRIORITY

    fun viewingArea(display:Box,dock:Box):Box=if(appOnly)display else dock
    fun closePreview()=if(framed)PreviewExit.PICK_AGAIN else PreviewExit.STOP
}
internal enum class PreviewExit { PICK_AGAIN, STOP }

// Coordinates are screen pixels. When the window moves, local touch
// coordinates move with it. Scale from the initial span, never the last frame.
internal data class FingerPair(val x:Float,val y:Float,val span:Float)

internal class PreviewPinch(private val start:Box,private val fingers:FingerPair,
                           private val room:Box,private val rail:Int,
                           private val minWidth:Int,private val minVideoHeight:Int){
    fun at(now:FingerPair):Box {
        val height=start.h-rail
        if(height<=0 || room.h<=rail || fingers.span<=0f)return start
        val limit=min(room.w.toFloat()/start.w,(room.h-rail).toFloat()/height)
        val floor=max(minWidth.toFloat()/start.w,minVideoHeight.toFloat()/height)
        val factor=(now.span/fingers.span).coerceIn(minOf(floor,limit,1f),limit)
        val w=(start.w*factor).roundToInt()
        val h=(height*factor).roundToInt()
        val x=now.x-(fingers.x-start.x)*w/start.w
        val y=now.y-rail-(fingers.y-start.y-rail)*h/height
        return room.place(w,h+rail,x.roundToInt(),y.roundToInt())
    }
}
