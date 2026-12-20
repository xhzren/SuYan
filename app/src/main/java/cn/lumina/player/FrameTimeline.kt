package cn.lumina.player

// Never switch the displayed texture in response to worker latency. This
// timeline is shared by beauty, split view, original and interpolation.
internal class FrameTimeline {
    private var stamp=0L
    private var wall=0L
    var latest=-1L
        private set
    var older=-1L
        private set
    private var delayed=false
    val target get()=if(delayed)older else latest
    val usePrevious get()=delayed

    fun reset(){
        stamp=0;wall=0;latest=-1;older=-1;delayed=false
    }
    fun append(ns:Long,elapsed:Long,playing:Boolean):Boolean {
        if(ns>0 && ns==stamp && latest>=0L)return false
        older=latest
        val ms=(ns-stamp)/1_000_000L
        // SurfaceTexture may carry media time or the decoder's scheduled
        // release time. Use only its delta, never compare the two clocks.
        val delta=if(ms in 1..500)ms else (elapsed-wall).coerceIn(1,500)
        latest=if(older<0)0 else older+delta
        stamp=ns;wall=elapsed
        delayed=playing && older>=0
        return true
    }
    fun drain(){delayed=false}

    // A projection has no playback-state callback. A repaint or an inference
    // completion must not drain the one-frame queue while samples are flowing.
    fun captureIdle(elapsed:Long):Boolean = latest>=0 && elapsed-wall>=IDLE_MS

    // Before latching the *next* shared image, allow the analysis already
    // in flight to finish. The limit is relative to the producer latch, not
    // the last wakeup, so a stalled worker cannot keep extending the wait.
    fun remainingAnalysisMs(elapsed:Long):Long =
        if(latest<0)0L else (ANALYSIS_MS-(elapsed-wall)).coerceIn(0L,ANALYSIS_MS)

    companion object {
        const val SAMPLE_MS=33L
        const val IDLE_MS=160L
        const val ANALYSIS_MS=85L
    }
}

internal class Results(val newest:Sample,val older:Sample?) {
    fun forFrame(id:Int,at:Long):Sample? {
        if(newest.epoch==id && newest.time<=at)return newest
        return older?.takeIf{it.epoch==id && it.time<=at}
    }
}
