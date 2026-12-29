package cn.lumina.player

// One attempt to resume a previously visible preview. Only wait for the
// first presentation on each new input. A paused movie may never send more.
internal class PreviewRecovery {
    enum class Action { NONE, RECONNECT, SHOW_RETRY }
    private var epoch:Int?=null
    private var since=0L
    private var retried=false
    var manual=false
        private set

    fun attached(id:Int,now:Long){
        epoch=id
        since=now
        manual=false
    }
    fun presented(id:Int):Boolean{
        if(epoch!=id)return false
        epoch=null
        manual=false
        return true
    }
    fun check(now:Long,delayMs:Int,received:Boolean):Action{
        if(epoch==null || manual || now-since<2000L+delayMs.coerceAtLeast(0))return Action.NONE
        // Never throw away a frame already queued for rendering or delay.
        if(!retried && !received){
            retried=true
            epoch=null
            return Action.RECONNECT
        }
        // A late presentation can still clear the message on its own.
        manual=true
        return Action.SHOW_RETRY
    }
}
