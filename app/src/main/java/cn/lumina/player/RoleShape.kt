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

internal data class ReferenceFace(val vector:FloatArray,val xyz:FloatArray)

internal class Role(val id:String,val name:String,val cover:ByteArray,val photos:List<ReferenceFace>){
    val shape=RoleShape(FloatArray(3*MESH_SIZE){i->photos.sumOf{it.xyz[i].toDouble()}.toFloat()/photos.size})
    fun score(vector:FloatArray)=photos.maxOf{cosine(it.vector,vector)}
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
// a common head coordinate system before averaging, never average screen XY.
internal class RoleShape(private val xyz:FloatArray){
    companion object {
        private val anchors=intArrayOf(33,133,362,263,168,6,197,1,4,98,327,127,356,93,323,10,151,116,345)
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
