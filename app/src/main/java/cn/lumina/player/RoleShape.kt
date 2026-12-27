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
                         val targets:List<TargetPhoto> = emptyList(),
                         val pairs:List<PhotoPair> = emptyList(),val plans:RolePlans=RolePlans()){
    init{require(photos.size in 1..MAX_PHOTOS && targets.size<=MAX_TARGETS && pairs.size<=MAX_PAIRS)}
    private val guide=if(targets.isEmpty())null else TargetGuide(photos,targets)
    fun personalize(base:Look,pose:ViewPose=ViewPose(0f,0f))=
        RoleGuidance.apply(plans.active?.look?:base,guide,pairs,pose)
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
    @JvmOverloads
    fun project(p:FloatArray,w:Int,h:Int,pose:ViewPose=ViewPose.from(p,w,h),
                content:FloatArray?=null):FloatArray {
        val base=shape.project(p,w,h,pose,content)
        if(views.isEmpty())return base
        val out=base.copyOf()
        var total=1f
        for((kind,template) in views){
            val k=pose.weight(kind)
            if(k<=0f)continue
            val q=template.project(p,w,h,pose,content)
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
        private val radii=floatArrayOf(.12f,.065f)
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
    private val points=anchors.map(::at)
    private class Camera(val center:V3,val x:Float,val y:Float,val u:V3,val v:V3,val scale:Float){
        fun dx(point:V3,observed:Float)=x+u.dot(point-center)-observed
        fun dy(point:V3,observed:Float)=y+v.dot(point-center)-observed
    }

    // Weighted weak perspective. The visible side changes with every pose,
    // so both the 3D centroid and the image origin must use the same weights.
    private fun fit(p:FloatArray,w:Int,h:Int,weights:FloatArray):Camera? {
        var sum=0f;var x=0f;var y=0f;var center=V3(0f,0f,0f)
        for(j in anchors.indices){
            val i=2*anchors[j];val k=weights[j]
            sum+=k;x+=k*p[i]*w;y+=k*p[i+1]*h
            center+=points[j]*k
        }
        if(sum<5f)return null
        center*=1f/sum;x/=sum;y/=sum
        var xx=.0001f;var yy=xx;var zz=xx
        var xy=0f;var xz=0f;var yz=0f
        var a=V3(0f,0f,0f);var b=a
        for(j in anchors.indices){
            val i=2*anchors[j]
            val v=points[j]-center
            val q=v*weights[j]
            xx+=q.x*v.x;yy+=q.y*v.y;zz+=q.z*v.z
            xy+=q.x*v.y;xz+=q.x*v.z;yz+=q.y*v.z
            a+=q*(p[i]*w-x);b+=q*(p[i+1]*h-y)
        }
        val r=V3(xx,xy,xz);val s=V3(xy,yy,yz);val t=V3(xz,yz,zz)
        val i=s.cross(t);val j=t.cross(r);val k=r.cross(s)
        val det=r.dot(i)
        if(det<1e-8f)return null
        fun solve(q:V3)=V3(i.dot(q),j.dot(q),k.dot(q))*(1f/det)
        val u=solve(a);val v=solve(b)
        val scale=(u.length()+v.length())*.5f
        val axis=u.cross(v)
        if(!scale.isFinite() || scale<6f || axis.length()<.38f*scale*scale)return null
        // Symmetric orthogonalization avoids assigning all shear to one axis.
        val normal=axis.unit()
        val right=(u+v.cross(normal)).unit()
        return Camera(center,x,y,right*scale,normal.cross(right)*scale,scale)
    }

    @JvmOverloads
    fun project(p:FloatArray,w:Int,h:Int,pose:ViewPose=ViewPose.from(p,w,h),
                content:FloatArray?=null):FloatArray {
        val span=max(6f,hypot((p[526]-p[66])*w,(p[527]-p[67])*h))
        val visible=FloatArray(anchors.size){j->
            val i=2*anchors[j]
            val room=if(content==null)min(min(p[i],1f-p[i])*w,min(p[i+1],1f-p[i+1])*h)
                else min(min(p[i]-content[0],content[2]-p[i])*w,min(p[i+1]-content[1],content[3]-p[i+1])*h)
            val inside=(.5f+room/(.16f*span)).coerceIn(0f,1f)
            // Strong yaw hides the cheek on the side towards the nose.
            val far=(points[j].x*pose.side*2f).coerceIn(0f,1f)
            inside*(1f-.82f*far*abs(pose.side))
        }
        val weights=visible.copyOf()
        var camera=fit(p,w,h,weights)?:return p
        fun error(j:Int):Float {
            val i=2*anchors[j]
            return hypot(camera.dx(points[j],p[i]*w),camera.dy(points[j],p[i+1]*h))/camera.scale
        }
        // Two bounded Cauchy reweightings. A bad temple or a hallucinated
        // eye must not rotate the projection of the whole visible cheek.
        for(radius in radii){
            for(j in anchors.indices){
                val e=error(j)/radius
                weights[j]=visible[j]/(1f+e*e)
            }
            camera=fit(p,w,h,weights)?:return p
        }
        var residual=0f
        for(j in anchors.indices)residual+=weights[j]*error(j)
        val support=weights.sum()
        val trust=((.14f-residual/support)/.10f).coerceIn(0f,1f)*
            ((support-5f)/5f).coerceIn(0f,1f)
        if(trust<=0f)return p
        val out=p.copyOf()
        val limit=camera.scale*.07f
        for(i in contour){
            val k=trust*if(i==152 || i==148 || i==377).42f else .84f
            val point=at(i)
            out[2*i]+=camera.dx(point,p[2*i]*w).coerceIn(-limit,limit)*k/w
            out[2*i+1]+=camera.dy(point,p[2*i+1]*h).coerceIn(-limit,limit)*k/h
        }
        return out
    }
}
