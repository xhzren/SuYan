package cn.lumina.player

import kotlin.math.*

internal const val MAX_PAIRS=8

/** Learn signed changes from two measurements of the same shot. Neither
 * picture contributes to recognition or to the canonical face template. */
internal data class PhotoPair(val original:TargetPhoto,val beauty:TargetPhoto,val pose:ViewPose){
    init{
        require(original.info.id!=beauty.info.id)
        require(pose.side in -1f..1f && pose.pitch in -1f..1f)
    }

    val delta=FloatArray(Knob.entries.size).apply{
        val a=original.shape;val b=beauty.shape
        fun change(k:Knob,d:Float,gain:Float,limit:Float){
            this[k.ordinal]=(d*gain).coerceIn(-limit,limit)
        }
        change(Knob.SLIM,a.width-b.width,3f,.24f)
        change(Knob.JAW,a.jaw-b.jaw,2.7f,.20f)
        change(Knob.EYES,b.eyes-a.eyes,7f,.24f)
        change(Knob.NOSE,a.nose-b.nose,6f,.22f)
        change(Knob.LIGHT,beauty.light-original.light,1.8f,.26f)
        change(Knob.RED,beauty.warmth-original.warmth,2f,.20f)
        change(Knob.SMOOTH,original.texture-beauty.texture,17f,.25f)
        change(Knob.CONTOUR,beauty.contrast-original.contrast,1.6f,.18f)
    }
    fun weight(view:ViewPose):Float{
        val x=view.side-pose.side;val y=view.pitch-pose.pitch
        return exp(-2.2f*(x*x+y*y))
    }

    companion object {
        fun learn(role:Role,before:MeasuredPhoto,after:MeasuredPhoto):PhotoPair{
            if(role.pairs.size>=MAX_PAIRS)throw PhotoProblem("配对已满，请先在详情移除一组")
            for(photo in listOf(before,after)){
                if(role.score(photo.vector)<.46f || photo.stats.info.missed>3)
                    throw PhotoProblem("请使用该角色脸部完整的原照和美颜照")
            }
            if(cosine(before.vector,after.vector)<.52f)
                throw PhotoProblem("两张照片不匹配，请选择同一画面的美颜前后照")
            val a=before.pose;val b=after.pose
            if(hypot(a.side-b.side,a.pitch-b.pitch)>.32f ||
                abs(before.opening-after.opening)>.12f ||
                before.stats.info.eyeSpan/after.stats.info.eyeSpan !in .75f..1.33f)
                throw PhotoProblem("角度、表情或尺寸差异较大，请用同一张原图美颜后再配对")
            val pair=PhotoPair(before.stats,after.stats,ViewPose((a.side+b.side)*.5f,(a.pitch+b.pitch)*.5f))
            if(pair.delta.all{abs(it)<.001f})throw PhotoProblem("没有可学习的变化，请检查所选照片")
            if(role.pairs.any{it.original.sameAs(pair.original) && it.beauty.sameAs(pair.beauty)})
                throw PhotoProblem("已学习过这组照片")
            return pair
        }
        private fun TargetPhoto.sameAs(other:TargetPhoto)=
            shape==other.shape && light==other.light && texture==other.texture &&
                warmth==other.warmth && contrast==other.contrast
    }
}

// Exists only during import. The codec writes measurements, never these vectors.
internal class MeasuredPhoto(val stats:TargetPhoto,val vector:FloatArray,val pose:ViewPose,val opening:Float)

/** One filter per detector, reset on a new identity token, seek or long gap.
 * A paused frame cannot integrate the same observation twice. */
internal class RolePoseFilter {
    private var token:Any?=null
    private var time=-1L
    private var pose=ViewPose(0f,0f)
    private var previous=pose
    fun observe(id:Any,pts:Long,current:ViewPose):ViewPose {
        val dt=pts-time
        if(id!==token || dt !in 0..300){
            pose=current;previous=current
        }else if(dt>0){
            // A single errant landmark cannot immediately switch the pose
            // weights. Speed up only on two observations in the same direction.
            fun step(a:Float,b:Float,last:Float):Float{
                val delta=b-a
                val consistent=if((last-a)*delta>0f)min(abs(last-a),abs(delta)) else 0f
                val follow=((consistent-.08f)/.34f).coerceIn(0f,1f)
                return a+delta.coerceIn(-.72f,.72f)*dt/(dt+100f-53f*follow)
            }
            pose=ViewPose(step(pose.side,current.side,previous.side),step(pose.pitch,current.pitch,previous.pitch))
            previous=current
        }
        time=pts;token=id
        return pose
    }
}

internal fun PhotoPair.summary():String{
    val changes=delta.indices.sortedByDescending{abs(delta[it])}.take(4).mapNotNull{i->
        val amount=(delta[i]*100).roundToInt()
        if(amount==0)null else Knob.entries[i].label+if(amount>0)" +$amount" else " $amount"
    }
    return "学习方向 · "+pose.category.title+"\n"+changes.joinToString("    ").ifEmpty{"变化较轻微"}
}
