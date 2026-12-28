package cn.lumina.player

import kotlin.math.*

// Stable storage order, independent of the order of the player sliders.
// A plan replaces the base recipe only. Target and pair guidance
// and the playback strength are still applied downstream.
internal enum class PlanStyle(val title:String,val hint:String,val finish:Finish,val contour:ContourStyle,
                              val baseline:List<Int>){
    //                                          smooth light red detail circles folds slim jaw eyes nose bridge contour
    NATURAL("原生精修","轻修肤质，保留五官特点",Finish.NATIVE,ContourStyle.NATURAL,
        listOf(34,24, 8,23,32,22,12,10,10, 9, 4,12)),
    FRESH("冻龄精修","柔和轮廓，淡化眼周暗沉",Finish.FROZEN,ContourStyle.YOUTH,
        listOf(58,37,12,13,66,46,27,19,26,20, 7,32)),
    SCULPT("精致立体","突出鼻梁与下颌层次",Finish.STANDARD,ContourStyle.SCULPT,
        listOf(40,25,10,30,34,25,28,29,18,32,19,46)),
    SWEET("幼态甜美","柔化下颌，突出眼神",Finish.YOUTH,ContourStyle.YOUTH,
        listOf(50,36,20,14,43,27,30,26,38,16, 6,28)),
    TEXTURE("高级质感","保留纹理，加强明暗层次",Finish.ADVANCED,ContourStyle.VFACE,
        listOf(29,20, 6,36,30,21,23,16,15,24,14,39)),
    CAMERA("极致上镜","增强肤质、五官与轮廓",Finish.CLASSIC,ContourStyle.GLOW,
        listOf(64,44,16,24,56,41,40,27,36,32,16,43))
}

internal data class BeautyPlan(val style:PlanStyle,val levels:List<Int>,val locks:Int=0,
                               val tunedFrom:List<Int>?=null){
    companion object {
        val keys=listOf(Knob.SMOOTH,Knob.LIGHT,Knob.RED,Knob.DETAIL,Knob.CIRCLES,Knob.FOLD,
            Knob.SLIM,Knob.JAW,Knob.EYES,Knob.NOSE,Knob.BRIDGE,Knob.CONTOUR)
        val limits=listOf(82,65,42,52,85,70,56,44,53,46,32,62)
    }
    init{
        require(levels.size==keys.size && levels.indices.all{levels[it] in 0..limits[it]})
        require(locks in 0 until (1 shl keys.size))
        if(tunedFrom!=null)require(tunedFrom.size==keys.size && keys.indices.all{
            tunedFrom[it] in 0..limits[it] && (!locked(it) || tunedFrom[it]==levels[it])
        })
    }
    fun locked(i:Int)=locks and (1 shl i)!=0
    // Locks guard automatic edits, never the user's own slider movements.
    fun regenerate(fresh:BeautyPlan):BeautyPlan{
        require(style==fresh.style)
        return copy(tunedFrom=null,levels=levels.mapIndexed{i,n->if(locked(i))n else fresh.levels[i]})
    }
    val look=Look.from(FloatArray(Knob.entries.size).apply{
        for((i,k) in keys.withIndex())this[k.ordinal]=levels[i]/100f
    },style.finish,Makeup(contour=style.contour))
    // Keep the pre-search recipe through adoption, saving and reopening.
    // Explicit edits start a new search from the user's actual settings.
    fun searchBase()=if(tunedFrom==null)this else copy(levels=tunedFrom,tunedFrom=null)
    fun edit(index:Int,value:Int)=if(levels[index]==value)this else
        copy(tunedFrom=null,levels=levels.toMutableList().apply{this[index]=value})
    fun withLocks(mask:Int)=if(mask==locks)this else copy(locks=mask,tunedFrom=null)
}

internal data class RolePlans(val selected:BeautyPlan?=null,val favorites:List<BeautyPlan> = emptyList(),
                             val enabled:Boolean=selected!=null,val others:List<BeautyPlan> = emptyList()){
    companion object { const val LIMIT=12 }
    init{
        require(selected!=null || (!enabled && others.isEmpty()))
        require(others.none{it.style==selected?.style} && others.distinctBy{it.style}.size==others.size)
        require(favorites.size<=LIMIT && favorites.distinct().size==favorites.size)
    }
    val active get()=selected?.takeIf{enabled}
    val saved get()=listOfNotNull(selected)+others
    val needsV9 get()=others.isNotEmpty() || selected?.tunedFrom!=null || favorites.any{it.tunedFrom!=null}
    fun use(plan:BeautyPlan)=copy(selected=plan,enabled=true,
        others=saved.filterNot{it.style==plan.style}.sortedBy{it.style.ordinal})
    fun restore(fresh:List<BeautyPlan>):List<BeautyPlan>{
        val byStyle=saved.associateBy{it.style}
        return fresh.map{byStyle[it.style]?:it}
    }
    fun pause()=copy(enabled=false)
    fun toggle(plan:BeautyPlan)=copy(favorites=if(plan in favorites)favorites-plan else favorites+plan)
    val empty get()=selected==null && favorites.isEmpty()
    val hasLocks get()=(selected?.locks?:0)!=0 || favorites.any{it.locks!=0}
    fun initial(choices:List<BeautyPlan>,preferred:String?):BeautyPlan =
        active ?: choices.firstOrNull{it.style.name==preferred} ?: choices.first()
}

internal fun ReferenceFace.acceptsSkin(embedding:FloatArray)=
    embedding.size==VECTOR_SIZE && cosine(vector,embedding)>=.46f

// Only transient measurements. Sample forehead and cheeks separately, so
// a single clipped, shaded or occluded patch cannot dominate by pixel count.
internal data class SkinSample(val light:Float,val texture:Float,val warmth:Float,val spread:Float,
                               val contrast:Float,val confidence:Float){
    companion object {
        fun measure(face:PhotoFace,w:Int,h:Int,rgb:(Int,Int)->Int):SkinSample? {
            val span=face.distance(33,263)
            if(!span.isFinite() || span<26)return null
            val radius=(span*.062f).roundToInt().coerceIn(2,16)
            fun y(c:Int)=((c shr 16 and 255)*.299f+(c shr 8 and 255)*.587f+(c and 255)*.114f)/255f
            val lights=mutableListOf<Float>()
            val textures=mutableListOf<Float>()
            val tones=mutableListOf<Float>()
            for(i in intArrayOf(151,50,280,205,425)){
                val x0=face.x(i).roundToInt();val y0=face.y(i).roundToInt()
                val lum=mutableListOf<Float>()
                val tone=mutableListOf<Float>()
                val detail=mutableListOf<Float>()
                for(v in y0-radius..y0+radius)for(x in x0-radius..x0+radius){
                    if(x !in 1 until w-1 || v !in 1 until h-1)continue
                    val c=rgb(x,v)
                    val l=y(c)
                    val r=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
                    if(l !in .14f.. .95f || r-b !in -12..145 || r-g !in -18..100)continue
                    val lap=abs(l-.25f*(y(rgb(x-1,v))+y(rgb(x+1,v))+y(rgb(x,v-1))+y(rgb(x,v+1))))
                    if(lap>.09f)continue
                    lum+=l;tone+=(r-g)/255f;detail+=lap
                }
                if(lum.size*2<(2*radius+1)*(2*radius+1))continue
                lum.sort();tone.sort();detail.sort()
                lights+=lum[lum.size/2];tones+=tone[tone.size/2];textures+=detail[detail.size*3/4]
            }
            if(lights.size<2)return null
            lights.sort();tones.sort();textures.sort()
            val mid=lights.size/2
            val contrast=lights.last()-lights.first()
            val spread=tones.last()-tones.first()
            val trust=(lights.size/5f)*min(1f,span/92f)*(1f-contrast-spread).coerceIn(.25f,1f)
            return SkinSample(lights[mid],textures[mid],tones[mid],spread,contrast,trust)
        }
    }
}

internal data class PlanAnalysis(val plans:List<BeautyPlan>,val angles:Int,val skinCount:Int,
                                val shapeConfidence:Float){
    companion object {
        fun generate(refs:List<ReferenceFace>,skin:List<SkinSample?>):PlanAnalysis {
            require(refs.size==skin.size && refs.isNotEmpty())
            val shapes=refs.map{Proportions.photo(it.xyz)}
            val groups=refs.groupingBy{it.view}.eachCount()
            // Cap total influence per direction. A repeated video pose
            // supplies no new view, even if it has many near-identical frames.
            val weights=refs.mapIndexed{i,ref->
                val view=when(ref.view){
                    ViewKind.FRONT->1f
                    ViewKind.LEFT,ViewKind.RIGHT->.55f
                    ViewKind.UP,ViewKind.DOWN->.63f
                    ViewKind.UNKNOWN->.45f
                }
                val framing=ref.info?.let{
                    min(1f,it.eyeSpan/95f)*(1f-it.missed/14f).coerceAtLeast(.1f)
                }?:.58f
                val visibility=skin[i]?.let{.60f+.4f*it.confidence}?:.67f
                view*framing*visibility*(.6f+.4f*(ref.origin?.quality?:1f))/groups.getValue(ref.view)
            }
            val valid=refs.indices.filter{shapes[it]!=null}
            val sampled=refs.indices.filter{skin[it]!=null}
            fun mass(indices:List<Int>)=indices.sumOf{weights[it].toDouble()}.toFloat()
            val trust=(mass(valid)/1.6f).coerceIn(0f,1f)
            // Weighted median, then a bounded correction for each adjacent view.
            fun metric(get:(Proportions)->Float,center:Float,range:Float):Float {
                if(valid.isEmpty())return 0f
                val total=mass(valid)
                fun value(i:Int)=(get(shapes[i]!!)-center)/range
                var sum=0f
                val median=value(valid.sortedBy(::value).first{sum+=weights[it];sum>=total*.5f})
                val delta=valid.sumOf{((value(it)-median).coerceIn(-.45f,.45f)*weights[it]).toDouble()}
                return (median+delta.toFloat()/total).coerceIn(-1f,1f)*trust
            }
            val width=metric({it.width},.765f,.105f)
            val jaw=metric({it.jaw},.785f,.105f)
            val eyes=-metric({it.eyes},.205f,.045f)
            val nose=metric({it.nose},.232f,.06f)
            fun tone(get:(SkinSample)->Float):Float {
                val total=mass(sampled).coerceAtLeast(.75f)
                return sampled.sumOf{i->
                    val s=skin[i]!!
                    (weights[i]*s.confidence*get(s).coerceIn(-1f,1f)).toDouble()
                }.toFloat()/total
            }
            val rough=tone{(it.texture-.009f)/.012f}
            val dark=tone{(.59f-it.light)/.26f}
            val red=tone{(it.warmth-.09f+it.spread*.5f)/.11f}
            val uneven=tone{(it.contrast-.09f)/.18f}
            val plans=PlanStyle.entries.map{style->
                val delta=listOf(15*rough+4*uneven,15*dark-3*uneven,-9*red, -10*rough-4*uneven,
                    10*dark+6*uneven,7*rough+4*uneven,15*width,12*jaw,13*eyes,12*nose,6*nose,-11*uneven)
                BeautyPlan(style,style.baseline.mapIndexed{i,base->
                    val scale=if(i in 6..10).42f+.58f*trust else 1f
                    (base*scale+delta[i]).roundToInt().coerceIn(0,BeautyPlan.limits[i])
                })
            }
            return PlanAnalysis(plans,valid.map{refs[it].view}.distinct().count{it!=ViewKind.UNKNOWN},
                sampled.size,trust)
        }
    }
}
