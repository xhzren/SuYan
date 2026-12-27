package cn.lumina.player

import kotlin.math.*

internal const val MESH_SIZE=468
internal const val VECTOR_SIZE=128
internal const val MAX_PHOTOS=12

internal fun cosine(a:FloatArray,b:FloatArray):Float {
    var dot=0f
    for(i in a.indices)dot+=a[i]*b[i]
    return dot
}

// Screen-relative orientation after removing roll. These are appearance
// buckets for contour fitting, not physical camera angles or match scores.
internal enum class ViewKind(val code:Int,val title:String) {
    UNKNOWN(0,"旧参考"),FRONT(1,"正面"),LEFT(2,"朝左"),RIGHT(3,"朝右"),DOWN(4,"低头"),UP(5,"仰头")
}

internal data class ViewPose(val side:Float,val pitch:Float){
    companion object {
        fun from(p:FloatArray,w:Int,h:Int):ViewPose {
            fun x(i:Int)=p[2*i]*w
            fun y(i:Int)=p[2*i+1]*h
            val dx=x(263)-x(33);val dy=y(263)-y(33)
            val ex=(x(33)+x(263))*.5f;val ey=(y(33)+y(263))*.5f
            fun depth(i:Int)=dx*(y(i)-ey)-dy*(x(i)-ex)
            val norm=dx*dx+dy*dy
            val mouth=(depth(61)+depth(291))*.5f
            if(norm<1f || mouth<.22f*norm)return ViewPose(0f,0f)
            val yaw=((x(1)-ex)*dx+(y(1)-ey)*dy)/norm
            return ViewPose((yaw/.42f).coerceIn(-1f,1f),((depth(1)/mouth-.59f)/.20f).coerceIn(-1f,1f))
        }
    }
    val category get()=when{
        max(abs(side),abs(pitch))<.55f -> ViewKind.FRONT
        abs(side)>abs(pitch) -> if(side<0)ViewKind.LEFT else ViewKind.RIGHT
        else -> if(pitch<0)ViewKind.UP else ViewKind.DOWN
    }
    fun weight(kind:ViewKind)=when(kind){
        ViewKind.LEFT -> max(0f,-side)
        ViewKind.RIGHT -> max(0f,side)
        ViewKind.DOWN -> max(0f,pitch)
        ViewKind.UP -> max(0f,-pitch)
        ViewKind.FRONT -> 1f-max(abs(side),abs(pitch))
        ViewKind.UNKNOWN -> 0f
    }
}

internal data class PhotoInfo(val id:java.util.UUID,val width:Int,val height:Int,val eyeSpan:Float,val missed:Int){
    init{
        require(width in 1..4096 && height in 1..4096)
        require(eyeSpan in 1f..hypot(width.toFloat(),height.toFloat()) && missed in 0..contour.size)
    }
}

internal data class ReferenceFace @JvmOverloads constructor(val vector:FloatArray,val xyz:FloatArray,val view:ViewKind=ViewKind.UNKNOWN,
                                  val info:PhotoInfo?=null,val origin:FrameOrigin?=null)

// Re-importing an old reference may supply its missing preview. A similar
// identity alone is insufficient to associate a picture with a record.
internal fun List<ReferenceFace>.importSlot(candidate:ReferenceFace):Int {
    val duplicate=indexOfFirst{cosine(it.vector,candidate.vector)>.9999f}
    if(duplicate>=0){
        val old=get(duplicate)
        if(old.info!=null || old.xyz.indices.any{abs(old.xyz[it]-candidate.xyz[it])>.0001f})
            throw PhotoProblem("重复照片")
        return duplicate
    }
    if(isNotEmpty() && cosine(first().vector,candidate.vector)<.38f)throw PhotoProblem("与首张照片不匹配")
    if(size>=MAX_PHOTOS)throw PhotoProblem("参考照已满，只能补回旧图")
    return size
}

internal data class Role @JvmOverloads constructor(val id:String,val name:String,val cover:ByteArray,val photos:List<ReferenceFace>,
                         val tuning:RoleTuning=RoleTuning(),val targets:List<TargetPhoto> = emptyList(),
                         val pairs:List<PhotoPair> = emptyList(),val plans:RolePlans=RolePlans()){
    init{require(photos.size in 1..MAX_PHOTOS && targets.size<=MAX_TARGETS && pairs.size<=MAX_PAIRS)}
    private val guide=if(targets.isEmpty())null else TargetGuide(photos,targets)
    fun personalize(base:Look,pose:ViewPose=ViewPose(0f,0f))=
        tuning.apply(plans.active?.look?:base,guide,pairs,pose)
    private val template=RoleShape.fuse(photos)
    private val shape=RoleShape(template)
    private val views=photos.groupBy{it.view}.filter{(view,refs)->
        view!=ViewKind.UNKNOWN && refs.size<photos.size
    }.mapValues{(_,refs)->
        val local=RoleShape.fuse(refs)
        // A single oblique photo must not pull a cheek away from consensus.
        RoleShape(FloatArray(local.size){i->template[i]+(local[i]-template[i]).coerceIn(-.045f,.045f)})
    }
    fun score(vector:FloatArray)=photos.maxOf{cosine(it.vector,vector)}

    // Mix bounded corrections continuously instead of switching templates when
    // the nearest view changes. Recognition still checks every reference.
    fun project(p:FloatArray,w:Int,h:Int,pose:ViewPose=ViewPose.from(p,w,h)):FloatArray {
        val base=shape.project(p,w,h)
        if(views.isEmpty())return base
        val out=base.copyOf()
        var total=1f
        for((kind,template) in views){
            val k=pose.weight(kind)
            if(k<=0f)continue
            val q=template.project(p,w,h)
            if(q===p)continue
            total+=k
            for(i in contour)for(j in 2*i..2*i+1)out[j]+=(q[j]-out[j])*(k/total)
        }
        return out
    }
}

private data class V3(val x:Float,val y:Float,val z:Float){
    operator fun minus(v:V3)=V3(x-v.x,y-v.y,z-v.z)
    operator fun plus(v:V3)=V3(x+v.x,y+v.y,z+v.z)
    operator fun times(k:Float)=V3(x*k,y*k,z*k)
    fun dot(v:V3)=x*v.x+y*v.y+z*v.z
    fun cross(v:V3)=V3(y*v.z-z*v.y,z*v.x-x*v.z,x*v.y-y*v.x)
    fun length()=sqrt(dot(this))
    fun unit()=this*(1f/max(1e-6f,length()))
}

// MediaPipe reports relative Z in units of image width. Register each view in
// a common head coordinate system before fusion, never average screen XY.
internal class RoleShape(private val xyz:FloatArray){
    companion object {
        private val anchors=intArrayOf(33,133,362,263,168,6,197,1,4,98,327,127,356,93,323,10,151,116,345)
        // Limit the influence of repeated poses and outlying coordinates.
        // Work in eye-span units after removing camera rotation and scale.
        fun fuse(refs:List<ReferenceFace>):FloatArray {
            if(refs.size==1)return refs.first().xyz
            val groups=refs.groupBy{it.view}.values
            val n=refs.size
            val samples=FloatArray(n)
            val weights=refs.map{ref->
                val q=ref.info?.let{
                    (.45f+.55f*(it.eyeSpan/110f).coerceAtMost(1f))*(1f-it.missed/18f).coerceAtLeast(.25f)
                }?:.7f
                q/refs.count{it.view==ref.view}
            }
            fun median(size:Int):Float{
                samples.sort(0,size)
                return (samples[size/2]+samples[(size-1)/2])*.5f
            }
            val centres=FloatArray(groups.size)
            return FloatArray(3*MESH_SIZE){i->
                groups.forEachIndexed{g,group->
                    group.forEachIndexed{j,ref->samples[j]=ref.xyz[i]}
                    centres[g]=median(group.size)
                }
                centres.copyInto(samples)
                val centre=median(groups.size)
                var sum=0f;var norm=0f
                for(j in refs.indices){
                    val delta=refs[j].xyz[i]-centre
                    val weight=weights[j]/(1f+delta*delta/(.06f*.06f))
                    sum+=weight*delta;norm+=weight
                }
                centre+sum/norm
            }
        }

        fun canonical(xyz:FloatArray):FloatArray {
            fun at(i:Int)=V3(xyz[3*i],xyz[3*i+1],xyz[3*i+2])
            val mid=(at(33)+at(263))*.5f
            val axis=at(263)-at(33)
            val span=axis.length()
            require(span>8f)
            val u=axis.unit()
            val n=u.cross(at(152)-at(10)).unit()
            require(n.length()>.99f)
            val v=n.cross(u)
            val out=FloatArray(3*MESH_SIZE)
            repeat(MESH_SIZE){i->
                val q=(at(i)-mid)*(1f/span)
                out[3*i]=q.dot(u);out[3*i+1]=q.dot(v);out[3*i+2]=q.dot(n)
            }
            require(out.all{it.isFinite() && abs(it)<4f})
            return out
        }
    }

    private fun at(i:Int)=V3(xyz[3*i],xyz[3*i+1],xyz[3*i+2])
    private val mean=anchors.fold(V3(0f,0f,0f)){a,i->a+at(i)}*(1f/anchors.size)
    // Precompute rows of (X'X)^-1 X'. Fit two weak-perspective camera axes
    // on the rigid landmarks, then remove shear and unequal scale.
    private val inverse=run {
        val centered=anchors.map{at(it)-mean}
        fun row(k:V3)=centered.fold(k*.0001f){sum,v->sum+v*v.dot(k)}
        val a=row(V3(1f,0f,0f));val b=row(V3(0f,1f,0f));val c=row(V3(0f,0f,1f))
        val det=max(1e-8f,a.dot(b.cross(c)))
        centered.map{V3(it.dot(b.cross(c)),it.dot(c.cross(a)),it.dot(a.cross(b)))*(1f/det)}
    }

    fun project(p:FloatArray,w:Int,h:Int):FloatArray {
        fun x(i:Int)=p[2*i]*w
        fun y(i:Int)=p[2*i+1]*h
        val cx=anchors.sumOf{x(it).toDouble()}.toFloat()/anchors.size
        val cy=anchors.sumOf{y(it).toDouble()}.toFloat()/anchors.size
        var u=V3(0f,0f,0f);var v=u
        for((j,i) in anchors.withIndex()){
            u+=inverse[j]*(x(i)-cx);v+=inverse[j]*(y(i)-cy)
        }
        val scale=(u.length()+v.length())*.5f
        if(scale<6f || u.cross(v).length()<.38f*scale*scale)return p
        val right=u.unit();val down=right.cross(v).unit().cross(right)
        fun dx(i:Int)=cx+scale*(at(i)-mean).dot(right)-x(i)
        fun dy(i:Int)=cy+scale*(at(i)-mean).dot(down)-y(i)
        val residual=anchors.sumOf{hypot(dx(it),dy(it)).toDouble()}.toFloat()/(anchors.size*scale)
        val trust=((.14f-residual)/.10f).coerceIn(0f,1f)
        if(trust==0f)return p
        val out=p.copyOf()
        // Keep expression and gaze live. Bound the correction in case the
        // reference mouth was open or one cheek has gone out of view.
        for(i in contour){
            val k=trust*if(i==152 || i==148 || i==377).42f else .84f
            val limit=scale*.07f
            out[2*i]+=dx(i).coerceIn(-limit,limit)*k/w
            out[2*i+1]+=dy(i).coerceIn(-limit,limit)*k/h
        }
        return out
    }
}
