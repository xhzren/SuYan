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

// Precompute the parts that depend only on the enrolled images. Playback
// still applies the current style and pose on every update.
internal class TargetGuide(identity:List<ReferenceFace>,targets:List<TargetPhoto>){
    private val shifts=FloatArray(Knob.entries.size)
    private val levels=FloatArray(Knob.entries.size){Float.NaN}
    init{
        require(targets.isNotEmpty())
        val neutral=identity.mapNotNull{Proportions.photo(it.xyz)}
        fun aim(metric:(TargetPhoto)->Float)=targets.map(metric).average().toFloat()
        if(neutral.isNotEmpty()){
            fun shift(metric:(Proportions)->Float)=neutral.map(metric).average().toFloat()-aim{metric(it.shape)}
            shifts[Knob.SLIM.ordinal]=(shift{it.width}*3f).coerceIn(-.24f,.24f)
            shifts[Knob.JAW.ordinal]=(shift{it.jaw}*2.7f).coerceIn(-.20f,.20f)
            shifts[Knob.EYES.ordinal]=(-shift{it.eyes}*7f).coerceIn(-.24f,.24f)
            shifts[Knob.NOSE.ordinal]=(shift{it.nose}*6f).coerceIn(-.22f,.22f)
        }
        val light=aim{it.light}
        levels[Knob.SMOOTH.ordinal]=.94f-aim{it.texture}*17f
        levels[Knob.RED.ordinal]=(aim{it.warmth}-.08f)*2f
        levels[Knob.LIGHT.ordinal]=(light-.40f)*1.8f
        levels[Knob.CIRCLES.ordinal]=.37f+light*.47f
        levels[Knob.CONTOUR.ordinal]=aim{it.contrast}*2.7f
    }

    fun delta(i:Int,base:Float):Float {
        val value=levels[i]
        return if(value.isNaN())shifts[i] else (value.coerceIn(0f,1f)-base).coerceIn(-.28f,.28f)
    }
}

internal object RoleGuidance {
    fun apply(base:Look,target:TargetGuide?,pairs:List<PhotoPair>,pose:ViewPose):Look {
        if(target==null && pairs.isEmpty())return base
        val v=base.values()
        // A whitening sweep must stay isolated, including its zero endpoint.
        // A paired reference must not silently enable unrelated controls here.
        if(base.whiteningOnly || v.all{it==0f})return base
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
        for(knob in Knob.entries){
            val strength=when(knob){
                Knob.SLIM,Knob.JAW,Knob.SMOOTH,Knob.RED->65
                Knob.EYES,Knob.NOSE->60
                Knob.LIGHT->if(base.light==0f)continue else 50
                Knob.CIRCLES->50
                Knob.CONTOUR->if(base.makeup.contour==ContourStyle.NONE)continue else 50
                else->continue
            }
            val k=knob.ordinal
            val ordinary=target?.delta(k,v[k])?:0f
            // A lighting-only pair must not cancel the target's shape.
            // Fade small measurement noise into the ordinary correction.
            var norm=0f;var sum=0f;var confidence=0f
            for(i in weights.indices){
                val d=pairs[i].delta[k]
                val evidence=weights[i]*min(1f,abs(d)/.04f)
                norm+=evidence
                sum+=d*evidence
                confidence=max(confidence,evidence)
            }
            val correction=if(norm>0f)ordinary+(sum/norm-ordinary)*confidence else ordinary
            add(knob,correction*strength*.01f)
        }
        return Look.from(v,base.finish,base.makeup)
    }
}
