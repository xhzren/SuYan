package cn.lumina.player

import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout

/** Renders just the projected task while selecting. No face processing,
 * screenshots or estimates of the target app's insets are needed here. */
internal class AppPicker(
    ctx:Context,selection:RegionPicker,source:CaptureInput,
    private val guard:(()->Unit)->Unit,
    private val connect:(CaptureInput,Surface)->Unit,
    private val disconnect:()->Unit
):FrameLayout(ctx),TextureView.SurfaceTextureListener {
    private var input=source.copy(region=Box(0,0,source.width,source.height))
    private val video=TextureView(ctx)
    private var target:Surface?=null
    private var ready=false
    private var closed=false
    init{
        setBackgroundColor(Color.BLACK)
        video.surfaceTextureListener=this
        video.addOnLayoutChangeListener{_,l,t,r,b,_,_,_,_->
            if(r>l && b>t)selection.limitTo(Box(l,t,r-l,b-t))
        }
        addView(video,LayoutParams(F,F,Gravity.CENTER))
        addView(selection,F,F)
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        super.onSizeChanged(w,h,oldw,oldh)
        if(w>0 && h>0)fit()
    }
    private fun fit(){
        if(width<=0 || height<=0)return
        val box=input.fittedIn(Box(0,0,width,height))
        video.layoutParams=LayoutParams(box.w,box.h,Gravity.CENTER)
    }
    fun resize(source:CaptureInput){
        input=source
        ready=false
        fit()
        target?.let{sink->
            disconnect()
            video.surfaceTexture?.setDefaultBufferSize(input.bufferW,input.bufferH)
            connect(input,sink)
        }
    }
    fun toSource(drag:Box):Box? {
        if(!ready || closed)return null
        val xy=IntArray(2)
        video.getLocationOnScreen(xy)
        val frame=Box(xy[0],xy[1],video.width,video.height)
        if(minOf(frame.right,drag.right)-maxOf(frame.x,drag.x)<context.dp(48) ||
            minOf(frame.bottom,drag.bottom)-maxOf(frame.y,drag.y)<context.dp(48))return null
        return input.selection(frame,drag)
    }
    override fun onSurfaceTextureAvailable(st:SurfaceTexture,w:Int,h:Int){
        if(closed)return
        guard{
            st.setDefaultBufferSize(input.bufferW,input.bufferH)
            val sink=Surface(st)
            target=sink
            connect(input,sink)
        }
    }
    override fun onSurfaceTextureSizeChanged(st:SurfaceTexture,w:Int,h:Int){
        if(!closed)st.setDefaultBufferSize(input.bufferW,input.bufferH)
    }
    override fun onSurfaceTextureUpdated(st:SurfaceTexture){ready=true}
    override fun onSurfaceTextureDestroyed(st:SurfaceTexture):Boolean{
        if(!closed && target!=null)guard{disconnect()}
        target?.release();target=null
        ready=false
        return true
    }
    fun release(){
        closed=true
        target?.release();target=null
    }
}
