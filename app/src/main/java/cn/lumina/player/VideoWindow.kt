package cn.lumina.player

import kotlin.math.*

// Immutable snapshot shared by touch handling and GL. Focus is in source
// coordinates, divider is a fraction of the *visible* width, independent of pan.
internal data class VideoWindow(val zoom:Float=1f,val cx:Float=.5f,val cy:Float=.5f,val split:Float=.5f) {
    val enlarged get()=zoom>1f
    val canReset get()=enlarged || abs(cx-.5f)>.00001f || abs(cy-.5f)>.00001f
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
    // Bilinear sampling already covers two adjacent texels. Widen the
    // footprint only when the small preview spans more than that per pixel.
    fun previewOffset(movieWidth:Int):Float {
        val span=movieWidth*du/width
        return min(span*.25f,max(0f,(span-2f)*.5f))
    }
    val line get()=left+split*width
    fun nearLine(x:Float,y:Float,radius:Float)=abs(line-x)<=radius && y>=top && y<=top+height
    fun fraction(x:Float)=((x-left)/width).coerceIn(0f,1f)
    fun dragSplit(x:Float,offset:Float)=fraction(if(x<=left || x>=left+width)x else x-offset)
    fun sourceX(x:Float)=u+(x-left)*du/width
    fun sourceY(y:Float)=v+(y-top)*dv/height
}

// Stack wide movies and pair tall ones horizontally. Both panes use
// identical source coordinates and scale, including during a pinch.
internal data class VideoSizePx(val w:Int,val h:Int,val movieW:Int,val movieH:Int,val dual:Boolean=false) {
    val valid get()=w>0 && h>0 && movieW>0 && movieH>0
    val stacked get()=dual && movieW>movieH
    private val paneW get()=if(dual && !stacked)max(1,w/2) else w
    private val paneH get()=if(stacked)max(1,h/2) else h
    fun crop(state:VideoWindow,second:Boolean=false,fill:Boolean=false,export:Boolean=false):Crop {
        // Stacked playback fills both halves. Export has a source-shaped
        // canvas of its own and keeps the complete frames, even after alignment.
        val tile=stacked && !export
        val c=state.fit(paneW,paneH,movieW,movieH,fill || tile)
        if(!dual)return c
        if(tile){
            // Give the lower pane any odd row without changing the shared UVs.
            return if(second)c.copy(top=paneH,height=max(1,h-paneH)) else c
        }
        // Put any letterboxing outside the pair, never between the panes.
        return if(stacked)c.copy(top=if(second)paneH else paneH-c.height)
            else c.copy(left=if(second)paneW else paneW-c.width)
    }

    // Keep the same source point under a moving pinch centre. A one-finger
    // translation is the same operation with an unchanged zoom factor.
    fun move(state:VideoWindow,ratio:Float,fromX:Float,fromY:Float,toX:Float,toY:Float):VideoWindow {
        if(!valid || !ratio.isFinite() || ratio<=0f)return state
        val z=(state.zoom*ratio).coerceIn(1f,6f)
        // A filled half-screen may already be cropped at the base zoom.
        if(z<=1f && !stacked)return state.reset()
        val second=dual && (if(stacked)fromY>=paneH else fromX>=paneW)
        val before=crop(state,second)
        val next=state.copy(zoom=z)
        val after=crop(next,second)
        // During zoom the inner edges stay together. Account for the pane
        // centre moving as external letterboxing shrinks, so the same
        // gesture on either copy always selects the same source region.
        val dx=if(dual && !stacked)toX-before.left+(after.width-before.width)*.5f else toX-after.left
        val dy=toY-after.top
        val x=before.sourceX(fromX)-dx*after.du/after.width
        val y=before.sourceY(fromY)-dy*after.dv/after.height
        return next.copy(cx=x.coerceIn(0f,1f-after.du)+after.du*.5f,
                         cy=y.coerceIn(0f,1f-after.dv)+after.dv*.5f)
    }
}
