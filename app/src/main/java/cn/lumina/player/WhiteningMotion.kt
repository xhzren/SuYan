package cn.lumina.player

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Video-wide colour correction has its own clock. A reliable colour sample
// says nothing about the current position of a jaw, an eye or a lip.
internal data class WhiteFrame(val gain:Float,val first:Complexion,val second:Complexion){
    companion object {
        val OFF=WhiteFrame(0f,Complexion.NONE,Complexion.NONE)
    }
}

internal fun SkinMatte?.whiteHint(time:Long):Complexion {
    if(this==null)return Complexion.NONE
    return complexion.copy(confidence=complexion.confidence*weightAt(time))
}

internal class WhiteningMotion {
    private data class State(val time:Long,val confirmed:Long,val output:WhiteFrame)
    private var current:State?=null
    private var prior:State?=null
    private var epoch=-1
    private var role:Any?=null

    fun reset(){
        current=null
        prior=null
        role=null
    }

    // A detector sample can be a frame older than the displayed image.
    // Verify the actual face patch on that image before permitting colour
    // alone. No stored pixels, old mask or geometry are ever composited.
    private fun confirmedPatch(sample:Sample,time:Long,target:Guide?):Boolean {
        val from=sample.guide?:return false
        if(sample.match!=null || target==null || time-sample.time !in 1L..90L)return false
        return sample.faces.any{p->
            if(p.size<936 || p.any{!it.isFinite() || it !in -3f..4f})return@any false
            val fit=Registration.fit(p,from,target,translationOnly=true)?:return@any false
            fit.error<12f && fit.travel<.18f && Registration.support(p,fit.points,from,target)>.74f
        }
    }

    fun frame(sample:Sample,time:Long,target:Guide?,mesh:FaceMesh,valid:Boolean,
              first:Complexion,second:Complexion):WhiteFrame {
        val id=sample.match?.token
        val last=current
        if(epoch!=sample.epoch || role!==id || (last!=null && time-last.time !in 0L..300L))reset()
        if(current?.time!=time)prior=current
        epoch=sample.epoch
        role=id
        val prev=prior
        val restricted=sample.match!=null && id==null
        val verified=!valid && (prev?.output?.gain?:0f)>0f && confirmedPatch(sample,time,target)
        val state=if(restricted || sample.time>time || (!valid && !verified)){
            State(time,-1L,WhiteFrame.OFF)
        }else{
            val strength=when{
                verified->1f // only the prior gain is allowed below
                mesh.skinOnly->(mesh.pose[13]/.72f).coerceAtMost(1f)
                mesh.nf==2->max(mesh.pose[13],mesh.pose[29])
                else->mesh.pose[13]
            }
            val detected=sample.faces.isNotEmpty() || mesh.skinOnly
            val confirmed=if(detected)sample.time else prev?.confirmed?:-1L
            val dt=(time-(prev?.time?:time)).toFloat()
            val old=prev?.output
            // Steady tracks retain the exact slider value. Do not pump the
            // whole picture with every tiny fluctuation of landmark quality.
            val gain=when{
                old==null->strength
                verified->old.gain
                !detected->{
                    // Ignore short holes between detections while the face
                    // tracker still confirms motion. Never extend its lifetime.
                    val fade=((time-confirmed-170L)/270f).coerceIn(0f,1f)
                    min(old.gain,1f-fade)
                }
                old.gain>=1f->1f
                else->{
                    val limit=((strength-.20f)/.66f).coerceIn(0f,1f)
                    min(old.gain+dt/400f,max(old.gain,limit*limit*(3f-2f*limit)))
                }
            }
            val frame=when{
                gain<=0f->WhiteFrame.OFF
                old==null || old.gain==0f->WhiteFrame(gain,first,second)
                else->blend(old,gain,first,second,dt)
            }
            State(time,confirmed,frame)
        }
        current=state
        return state.output
    }

    // These two colour directions drive a symmetric rejection function
    // over the whole frame. Match by hue, never by face-list position.
    private fun blend(old:WhiteFrame,gain:Float,a:Complexion,b:Complexion,dt:Float):WhiteFrame {
        fun distance(x:Complexion,y:Complexion)=
            if(x.confidence==0f || y.confidence==0f).30f else abs(x.hue-y.hue)
        fun step(x:Complexion,y:Complexion):Complexion {
            if(x==y)return x
            val k=dt/(dt+110f)
            val confidence=x.confidence+((y.confidence-x.confidence)*k).coerceIn(-dt/260f,dt/260f)
            if(confidence<.002f && y.confidence==0f)return Complexion.NONE
            val hue=when{
                x.confidence==0f->y.hue
                y.confidence==0f->x.hue
                else->x.hue+((y.hue-x.hue)*k).coerceIn(-dt*.00038f,dt*.00038f)
            }
            return Complexion(hue,confidence)
        }
        val swap=distance(old.first,b)+distance(old.second,a)<distance(old.first,a)+distance(old.second,b)
        return WhiteFrame(gain,step(old.first,if(swap)b else a),step(old.second,if(swap)a else b))
    }
}
