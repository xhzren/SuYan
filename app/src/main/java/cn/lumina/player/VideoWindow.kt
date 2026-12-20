package cn.lumina.player

import kotlin.math.*

// Immutable snapshot shared by touch handling and GL. Focus is in source
// coordinates, divider is a fraction of the *visible* width, independent of pan.
internal data class VideoWindow(val zoom:Float=1f,val cx:Float=.5f,val cy:Float=.5f,val split:Float=.5f) {
    val enlarged get()=zoom>1f
    fun reset()=VideoWindow(split=split)
    fun fit(w:Int,h:Int,videoW:Int,videoH:Int,fill:Boolean=false):Crop {
        val sx=w.toFloat()/videoW
        val sy=h.toFloat()/videoH
        val fit=if(fill)max(sx,sy) else min(sx,sy)
        val fullW=max(1f,videoW*fit*zoom)
        val fullH=max(1f,videoH*fit*zoom)
        val width=min(w,fullW.roundToInt())
        val height=min(h,fullH.roundToInt())
        val du=if(fullW<=w)1f else width/fullW
        val dv=if(fullH<=h)1f else height/fullH
        return Crop((w-width)/2,(h-height)/2,width,height,
            (cx-du*.5f).coerceIn(0f,1f-du),(cy-dv*.5f).coerceIn(0f,1f-dv),du,dv,split)
    }
}

internal data class Crop(val left:Int,val top:Int,val width:Int,val height:Int,
                         val u:Float,val v:Float,val du:Float,val dv:Float,val split:Float) {
    val line get()=left+split*width
    fun nearLine(x:Float,y:Float,radius:Float)=abs(line-x)<=radius && y>=top && y<=top+height
    fun fraction(x:Float)=((x-left)/width).coerceIn(0f,1f)
    fun sourceX(x:Float)=u+(x-left)*du/width
    fun sourceY(y:Float)=v+(y-top)*dv/height
}

internal data class VideoSizePx(val w:Int,val h:Int,val movieW:Int,val movieH:Int) {
    val valid get()=w>0 && h>0 && movieW>0 && movieH>0
    fun crop(state:VideoWindow)=state.fit(w,h,movieW,movieH)

    // Keep the same source point under a moving pinch centre. A one-finger
    // translation is the same operation with an unchanged zoom factor.
    fun move(state:VideoWindow,ratio:Float,fromX:Float,fromY:Float,toX:Float,toY:Float):VideoWindow {
        if(!valid || !ratio.isFinite() || ratio<=0f)return state
        val z=(state.zoom*ratio).coerceIn(1f,6f)
        if(z<=1f)return state.reset()
        val before=crop(state)
        val next=state.copy(zoom=z)
        val after=crop(next)
        val x=before.sourceX(fromX)-(toX-after.left)*after.du/after.width
        val y=before.sourceY(fromY)-(toY-after.top)*after.dv/after.height
        return next.copy(cx=x.coerceIn(0f,1f-after.du)+after.du*.5f,
                         cy=y.coerceIn(0f,1f-after.dv)+after.dv*.5f)
    }
}
