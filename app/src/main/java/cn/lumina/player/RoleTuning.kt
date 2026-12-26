package cn.lumina.player

import kotlin.math.*

internal const val MAX_TARGETS=3

// Do not put targets in the identity gallery. Only these measurements and
// the encrypted preview survive import, never an extra recognition vector.
internal data class TargetPhoto(val info:PhotoInfo,val view:ViewKind,val shape:Proportions,
                               val light:Float,val texture:Float,val warmth:Float,val contrast:Float){
    init{
        require(shape.width in .49f..1.16f && shape.jaw in .4f..1.15f &&
            shape.eyes in .085f.. .355f && shape.nose in .09f.. .41f)
        require(listOf(light,texture,warmth,contrast).all{it in 0f..1f})
    }
    companion object {
        fun measure(info:PhotoInfo,view:ViewKind,xyz:FloatArray,face:PhotoFace,
                    rgb:(Int,Int)->Int):TargetPhoto {
            val shape=Proportions.photo(xyz)?:throw PhotoProblem("目标照五官不完整，请换清晰正面照")
            // Cheek and forehead patches, sampled at a face-relative radius.
            val r=(info.eyeSpan*.058f).roundToInt().coerceIn(2,24)
            val light=mutableListOf<Float>()
            val redness=mutableListOf<Float>()
            val texture=mutableListOf<Float>()
            fun y(c:Int)=((c shr 16 and 255)*.299f+(c shr 8 and 255)*.587f+(c and 255)*.114f)/255f
            for(i in intArrayOf(50,280,205,425,151)){
                val cx=face.x(i).roundToInt();val cy=face.y(i).roundToInt()
                for(dy in -r..r)for(dx in -r..r){
                    val x=cx+dx;val v=cy+dy
                    if(x !in 1 until info.width-1 || v !in 1 until info.height-1)continue
                    val c=rgb(x,v)
                    val l=y(c)
                    if(l !in .18f.. .95f || (c shr 16 and 255)<(c and 255)-12)continue
                    light.add(l)
                    redness.add(((c shr 16 and 255)-(c shr 8 and 255))/255f)
                    texture.add(abs(l-(y(rgb(x-1,v))+y(rgb(x+1,v))+y(rgb(x,v-1))+y(rgb(x,v+1)))*.25f))
                }
            }
            if(light.size<36)throw PhotoProblem("目标照肤色采样不足，请换光线均匀的照片")
            light.sort();redness.sort();texture.sort()
            val n=light.size
            return TargetPhoto(info,view,shape,light[n/2],texture[n*3/4],
                redness[n/2].coerceIn(0f,1f),light[n*9/10]-light[n/10])
        }
    }
}

internal data class RoleTuning(
    val offsets:List<Int> = List(6){0},
    val guidance:List<Int> = listOf(65,60,65,50)
){
    companion object {
        val knobs=listOf(Knob.SMOOTH,Knob.LIGHT,Knob.SLIM,Knob.EYES,Knob.NOSE,Knob.DETAIL)
        val labels=listOf("脸型参考","五官参考","肤质参考","光影参考")
    }
    init{
        require(offsets.size==knobs.size && offsets.all{it in -50..50})
        require(guidance.size==labels.size && guidance.all{it in 0..100})
    }

    // Solve relative to the subject's own canonical shape. Bound corrections
    // so a wide lens or expression in a target cannot dictate a new face.
    fun apply(base:Look,identity:List<ReferenceFace>,targets:List<TargetPhoto>,
              pairs:List<PhotoPair> = emptyList(),pose:ViewPose=ViewPose(0f,0f)):Look {
        if(offsets.all{it==0} && ((targets.isEmpty() && pairs.isEmpty()) || guidance.all{it==0}))return base
        val v=base.values()
        // Only reduce the role-specific geometry. The common style, the
        // adaptive renderer and the user's total-strength slider stay intact.
        val geometry=1f-.55f*pose.side*pose.side-.25f*pose.pitch*pose.pitch
        fun add(k:Knob,d:Float){
            val factor=when(k){
                Knob.SLIM,Knob.JAW,Knob.NOSE,Knob.EYES->geometry
                else->1f
            }
            v[k.ordinal]+=d*factor
        }
        val weights=FloatArray(pairs.size){pairs[it].weight(pose)}
        val confidence=weights.maxOrNull()?:0f
        val (face,features,skin,light)=guidance.map{it*.01f*(1f-confidence)}
        if(targets.isNotEmpty()){
            val neutral=identity.mapNotNull{Proportions.photo(it.xyz)}
            fun aim(metric:(TargetPhoto)->Float)=targets.map(metric).average().toFloat()
            if(neutral.isNotEmpty()){
                fun shift(metric:(Proportions)->Float)=neutral.map(metric).average().toFloat()-aim{metric(it.shape)}
                add(Knob.SLIM,face*(shift{it.width}*3f).coerceIn(-.24f,.24f))
                add(Knob.JAW,face*(shift{it.jaw}*2.7f).coerceIn(-.20f,.20f))
                add(Knob.EYES,features*(-shift{it.eyes}*7f).coerceIn(-.24f,.24f))
                add(Knob.NOSE,features*(shift{it.nose}*6f).coerceIn(-.22f,.22f))
            }
            fun towards(k:Knob,value:Float,gain:Float){
                add(k,gain*(value.coerceIn(0f,1f)-v[k.ordinal]).coerceIn(-.28f,.28f))
            }
            towards(Knob.SMOOTH,.94f-aim{it.texture}*17f,skin)
            towards(Knob.RED,(aim{it.warmth}-.08f)*2f,skin)
            towards(Knob.LIGHT,(aim{it.light}-.40f)*1.8f,light)
            towards(Knob.CIRCLES,.37f+aim{it.light}*.47f,light)
            if(base.makeup.contour!=ContourStyle.NONE)
                towards(Knob.CONTOUR,aim{it.contrast}*2.7f,light)
        }
        if(confidence>0f){
            val norm=weights.sum()
            for(knob in Knob.entries){
                val group=when(knob){
                    Knob.SLIM,Knob.JAW->0
                    Knob.EYES,Knob.NOSE->1
                    Knob.SMOOTH,Knob.RED->2
                    Knob.LIGHT->3
                    Knob.CONTOUR->if(base.makeup.contour==ContourStyle.NONE)continue else 3
                    else->continue
                }
                var delta=0f
                for(i in weights.indices)delta+=pairs[i].delta[knob.ordinal]*weights[i]
                add(knob,delta/norm*confidence*guidance[group]*.01f)
            }
        }
        for((i,knob) in knobs.withIndex())add(knob,offsets[i]*.01f)
        return Look.from(v,base.finish,base.makeup)
    }
}
