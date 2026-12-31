package cn.lumina.player

// Keep the capture pass-through gate closed even for a temporary "hold for
// original" redraw. Entering touch always requires another explicit action.
internal val Controls.allowsPreviewTouch get()=comparison==Comparison.OFF

// Use the same source and pane dimensions as Film.display. A small window
// reserves two fingers for resizing the window, not zooming the video.
internal fun CaptureInput.previewSize(width:Int,height:Int,inset:Int,mode:Comparison)=
    VideoSizePx(width,height-inset,videoW,videoH,mode==Comparison.DUAL)

// Decide once at DOWN who owns a drag. Keep the hit offset so the white line
// does not jump to the centre of the finger on the first movement.
internal fun VideoSizePx.previewDrag(mode:Comparison,start:VideoWindow,
                                    x:Float,y:Float,radius:Float):((Float,Float)->VideoWindow)? {
    if(!valid || y !in 0f..h.toFloat())return null
    if(mode==Comparison.AXIS){
        val crop=crop(start)
        if(!crop.nearLine(x,y,radius))return null
        val offset=x-crop.line
        return {px,_->start.copy(split=crop.dragSplit(px,offset))}
    }
    if(mode==Comparison.DUAL && stacked)return {px,py->move(start,1f,x,y,px,py)}
    return null
}

// Reserve the drag handle even at the minimum 184 dp width. The expand
// shortcut can give way to tapping the video in the narrowest small windows.
internal class PreviewToolbar(width:Int,large:Boolean,dp:(Int)->Int){
    val expand=large || width>=dp(216)
    val settings=large && width>=dp(260)
    val fit=large && width>=dp(316)
    val beauty=if(width>=dp(246))dp(48) else dp(40)
    private val symbols=4+(if(expand)1 else 0)+(if(settings)1 else 0)
    private val available=width-beauty-(if(fit)dp(44) else 0)
    private val label=if(available>=dp(46)+symbols*dp(30))dp(46) else dp(26)
    val key=((available-label)/symbols).coerceIn(1,dp(38))
    val narrow=available-key*symbols<dp(46)
}
