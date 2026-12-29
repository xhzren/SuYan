package cn.lumina.player

import ai.onnxruntime.*
import java.nio.*
import kotlin.math.*

// Inverse similarity from the canonical 112x112 SFace image to the source.
// Both the Android gallery path and the GLES readback supply top-down RGBA.
internal data class FaceCrop(val x:Float,val y:Float,val a:Float,val b:Float){
    companion object {
        private val template=floatArrayOf(38.2946f,51.6963f,73.5318f,51.5014f,56.0252f,71.7366f,41.5493f,92.3655f,70.7299f,92.2041f)
        fun align(p:FloatArray,w:Int,h:Int):FaceCrop? {
            val src=FloatArray(10)
            for((i,j) in intArrayOf(33,263,1,61,291).withIndex()){
                val inner=when(j){33->133;263->362;else->j}
                src[2*i]=(p[2*j]+p[2*inner])*.5f*w
                src[2*i+1]=(p[2*j+1]+p[2*inner+1])*.5f*h
            }
            if(src.any{!it.isFinite()} || hypot(src[0]-src[2],src[1]-src[3])<8f)return null
            fun avg(q:FloatArray,i:Int)=(q[i]+q[i+2]+q[i+4]+q[i+6]+q[i+8])*.2f
            val u=avg(template,0);val v=avg(template,1)
            val cx=avg(src,0);val cy=avg(src,1)
            var dot=0f;var cross=0f;var den=0f
            for(i in 0..8 step 2){
                val dx=template[i]-u;val dy=template[i+1]-v
                val x=src[i]-cx;val y=src[i+1]-cy
                dot+=dx*x+dy*y;cross+=dx*y-dy*x;den+=dx*dx+dy*dy
            }
            val a=dot/den;val b=cross/den
            return FaceCrop(cx-u*a+v*b,cy-u*b-v*a,a,b)
        }
        // Coordinates also used by the final shader to reproject the matte.
        fun portrait(p:FloatArray,w:Int,h:Int):FaceCrop {
            val a=(p[526]-p[66])*w*3.2f/256f;val b=(p[527]-p[67])*h*3.2f/256f
            return FaceCrop((p[526]+p[66])*.5f*w-128*a+104*b,(p[527]+p[67])*.5f*h-128*b-104*a,a,b)
        }
    }

    fun sample(rgba:ByteBuffer,w:Int,h:Int,dest:FloatBuffer,segment:Boolean=false){
        val n=if(segment)256 else 112
        dest.clear()
        for(j in 0 until n)for(i in 0 until n){
            val u=(x+a*i-b*j).coerceIn(0f,w-1f)
            val v=(y+b*i+a*j).coerceIn(0f,h-1f)
            val ix=min(w-2,u.toInt());val iy=min(h-2,v.toInt())
            val dx=u-ix;val dy=v-iy
            val start=4*(iy*w+ix)
            for(k in 0..2){
                val t=start+k;val s=t+4*w
                val top=(rgba.get(t).toInt() and 255)*(1-dx)+(rgba.get(t+4).toInt() and 255)*dx
                val bot=(rgba.get(s).toInt() and 255)*(1-dx)+(rgba.get(s+4).toInt() and 255)*dx
                val value=top*(1-dy)+bot*dy
                if(segment)dest.put(value/127.5f-1f) else dest.put(k*n*n+j*n+i,value)
            }
        }
        dest.rewind()
    }
}

internal class IdentityModel(model:ByteArray):AutoCloseable{
    private val env=OrtEnvironment.getEnvironment()
    private val session=OrtSession.SessionOptions().use {
        it.setIntraOpNumThreads(2);it.setInterOpNumThreads(1)
        it.addConfigEntry("session.intra_op.allow_spinning","0")
        it.addConfigEntry("session.inter_op.allow_spinning","0")
        it.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
        env.createSession(model,it)
    }
    private val input=direct(3*112*112*4).asFloatBuffer()
    fun vector(p:FloatArray,pixels:ByteBuffer,w:Int,h:Int,accept:((FloatBuffer)->Boolean)?=null):FloatArray? {
        val crop=FaceCrop.align(p,w,h)?:return null
        crop.sample(pixels,w,h,input)
        if(accept!=null && !accept(input))return null
        OnnxTensor.createTensor(env,input,longArrayOf(1,3,112,112)).use { tensor->
            session.run(mapOf("data" to tensor)).use { out->
                val vector=((out[0].value as Array<*>)[0] as FloatArray)
                val length=sqrt(cosine(vector,vector))
                if(!length.isFinite() || length<.0001f || vector.size!=VECTOR_SIZE)return null
                return FloatArray(vector.size){vector[it]/length}
            }
        }
    }
    override fun close()=session.close()
}

// The detector supplies at most two faces. Retain only a coarse normalized
// box for the non-selected one, never a second identity or a moving skin edge.
internal class OtherFace(points:FloatArray, val time:Long) {
    private val left=contour.minOf{points[2*it]}
    private val right=contour.maxOf{points[2*it]}
    private val top=contour.minOf{points[2*it+1]}
    private val bottom=contour.maxOf{points[2*it+1]}

    fun writeTo(box:FloatArray,pts:Long){
        if(pts<time || pts-time>=400L || right<=left || bottom<=top)return
        box[0]=(left+right)*.5f;box[1]=(top+bottom)*.5f
        box[2]=(right-left)*.5f;box[3]=(bottom-top)*.5f
        // Hold through a short missed detection, then release on the video clock.
        box[4]=((400L-(pts-time))/200f).coerceAtMost(1f)
    }
}

// Never recycle a confirmed identity just because a different face moved
// into the same rectangle. Recheck cuts, competing faces and weak matches.
internal class RoleGate {
    private var anchor:FloatArray?=null
    private var image:Guide?=null
    private var verified=-1L
    private var observed=-1L
    private var detected=-1L
    private var established=false
    private class Negative(val p:FloatArray,val guide:Guide,val time:Long,val id:Int)
    private var rejected:Negative?=null
    private var epoch=-1
    var token=Any()
        private set
    var otherFace:OtherFace?=null
        private set
    fun clear(){anchor=null;image=null;verified=-1;detected=-1;established=false;rejected=null;token=Any();otherFace=null}

    fun select(faces:List<FloatArray>,guide:Guide,time:Long,id:Int,score:(FloatArray)->Float):FloatArray?{
        if(epoch!=id || time<observed)clear()
        epoch=id
        observed=time
        // Repeated clear non-matches on a still shot need no new embedding.
        // Cache only a negative decision and never extend it on a cache hit.
        val no=rejected
        if(no!=null && no.id==id && time-no.time in 0..145 && faces.size==1 &&
            Registration.support(no.p,faces.single(),no.guide,guide)>.90f)return null
        rejected=null
        if(anchor!=null && time-verified>380)clear()
        val old=anchor
        fun related(p:FloatArray,minimum:Float=.78f):Boolean {
            if(old==null)return false
            val span=hypot((old[468]-old[908])*guide.w,(old[469]-old[909])*guide.h)
            return hypot((p[8]-old[8])*guide.w,(p[9]-old[9])*guide.h)<.36f*span &&
                Registration.support(old,p,image!!,guide)>minimum
        }
        fun registered():FloatArray? {
            // Keep a hard deadline on both detection and verification. A
            // prediction never renews either one. With only a single hit,
            // keep the original short limit.
            if(old==null || time-detected>(if(established)300 else 180) || time-verified>315)return null
            val minimum=if(time-verified>180).86f else .78f
            fun fit(translation:Boolean):FloatArray? {
                val m=Registration.fit(old,image!!,guide,shared=true,translationOnly=translation)?:return null
                return m.points.takeIf{m.error<10f && related(it,minimum)}
            }
            return fit(false)?:fit(true)
        }
        if(faces.isEmpty()){
            registered()?.let{return it}
            clear();return null
        }
        if(faces.size==1 && time-verified<215 && related(faces[0])){
            // A nod can move far from the last SFace check in six frames.
            // Follow real observations, never a prediction. The identity
            // deadline stays fixed at the last explicit verification.
            anchor=faces[0];image=guide;detected=time;established=true
            return faces[0]
        }
        val ranked=faces.map{it to score(it)}.sortedByDescending{it.second}
        val (p,similarity)=ranked.first()
        val continuing=related(p)
        val threshold=if(continuing).36f else .46f
        // An unstable eye or jaw can misalign SFace during a roll. Allow
        // one independently scored optical crop on borderline single hits.
        if(faces.size==1 && established && similarity>=.26f && similarity<threshold){
            val q=registered()
            if(q!=null){
                val span=hypot((q[468]-q[908])*guide.w,(q[469]-q[909])*guide.h)
                if(hypot((p[8]-q[8])*guide.w,(p[9]-q[9])*guide.h)<.25f*span &&
                    score(q) in .46f..1.001f)return q
            }
        }
        if(!similarity.isFinite() || similarity<threshold ||
            (ranked.size>1 && similarity-ranked[1].second<.065f)){
            clear()
            if(faces.size==1 && similarity<.26f)rejected=Negative(p,guide,time,id)
            return null
        }
        established=continuing
        if(!continuing){token=Any();otherFace=null}
        if(ranked.size>1)otherFace=OtherFace(ranked[1].first,time)
        anchor=p;image=guide;verified=time;detected=time
        return p
    }
}
