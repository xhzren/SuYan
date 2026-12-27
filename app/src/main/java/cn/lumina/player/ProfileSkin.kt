package cn.lumina.player

import java.nio.FloatBuffer
import kotlin.math.*

// A separate, skin-only observation. Never pass this to identity, template
// learning, FaceMesh tracking, makeup or the geometry warp as landmarks.
data class ProfileSkin(val x:Float,val y:Float,val width:Float,val height:Float,
                       val eyeX:Float,val eyeY:Float,val lipX:Float,val lipY:Float,
                       val side:Int,val strength:Float=0f) {
    private fun move(dx:Float,dy:Float)=copy(x=x+dx,y=y+dy,eyeX=eyeX+dx,eyeY=eyeY+dy,
        lipX=lipX+dx,lipY=lipY+dy)

    // Compare the actual cheek and eye texture to the detector frame. Never
    // accumulate offsets, infer scale from hair or draw on a blank patch.
    fun follow(src:Guide,dst:Guide):ProfileSkin? {
        if(src.w!=dst.w || src.h!=dst.h)return null
        val a=src.fine?:src
        val b=dst.fine?:dst
        if(a.w!=b.w || a.h!=b.h)return null
        val w=width*a.w;val h=height*a.h
        val cx=x*a.w-.5f;val cy=y*a.h-.5f
        if(w<8f || h<12f)return null
        val radius=min(10,(w*.41f).roundToInt())
        var best=Float.MAX_VALUE
        var tx=0;var ty=0
        // Allow for a change in exposure as well as motion. A bright stage
        // light can change the entire patch while its edges remain aligned.
        fun probe(i:Int,j:Int){
            var sum=0;var n=0
            var sa=0;var sb=0;var aa=0;var bb=0;var ab=0
            for(v in -4..3)for(u in -3..3){
                val px=(cx+u*w*.115f).roundToInt()
                val py=(cy+v*h*.075f).roundToInt()
                if(min(px,px+i)<0 || max(px,px+i)>=a.w || min(py,py+j)<0 || max(py,py+j)>=a.h)continue
                val s=a.at(px,py);val t=b.at(px+i,py+j)
                sa+=s;sb+=t;aa+=s*s;bb+=t*t;ab+=s*t
                sum+=abs(s-t);n++
            }
            if(n<48 || abs(sa-sb)>n*28)return
            val va=aa-sa*sa/n;val vb=bb-sb*sb/n
            if(min(va,vb)<n*36 || min(va,vb)<.22f*max(va,vb))return
            val correlation=(ab-sa*sb/n)/sqrt(va.toFloat()*vb)
            val error=sum.toFloat()/n
            if(correlation<.58f || error>34f || (error>22f && correlation<.72f))return
            val cost=error+24f*(1f-correlation)+.22f*(abs(i)+abs(j))
            if(cost<best){best=cost;tx=i;ty=j}
        }
        probe(0,0)
        // A two-pixel coarse grid misses pure one-pixel motion on one
        // axis. Always compare the immediate neighbours before widening.
        if(best>2f && w>=20f){
            for(j in -1..1)for(i in -1..1)if(i!=0 || j!=0)probe(i,j)
        }
        if(best>2f){
            val stride=if(w<20f)1 else 2
            for(j in -radius..radius step stride)for(i in -radius..radius step stride)probe(i,j)
            val x=tx;val y=ty
            for(j in y-1..y+1)for(i in x-1..x+1)probe(i,j)
        }
        if(best==Float.MAX_VALUE)return null
        return move(tx.toFloat()/a.w,ty.toFloat()/a.h)
    }

    fun blend(prior:ProfileSkin):ProfileSkin {
        fun damp(a:Float,b:Float)=a*.38f+b*.62f
        return copy(x=damp(x,prior.x),y=damp(y,prior.y),width=damp(width,prior.width),
            height=damp(height,prior.height),eyeX=damp(eyeX,prior.eyeX),eyeY=damp(eyeY,prior.eyeY),
            lipX=damp(lipX,prior.lipX),lipY=damp(lipY,prior.lipY),
            strength=min(.72f,prior.strength+.24f))
    }

    // The mask ends inside the measured box. Cut out the visible eye and
    // mouth instead of extrapolating a second eye across the silhouette.
    fun mask(fill:FloatBuffer,cut:FloatBuffer){
        fun ellipse(buffer:FloatBuffer,cx:Float,cy:Float,rx:Float,ry:Float,inside:Float){
            fun vertex(i:Int,r:Float,weight:Float){
                val angle=i*(PI/12)
                val k=if(buffer===fill)weight*strength else 1f-weight
                buffer.put(cx+rx*r*cos(angle).toFloat()).put(cy+ry*r*sin(angle).toFloat())
                    .put(k).put(k).put(0f)
            }
            for(i in 0 until 24){
                vertex(i,0f,1f);vertex(i,inside,1f);vertex(i+1,inside,1f)
                vertex(i,inside,1f);vertex(i,1f,0f);vertex(i+1,inside,1f)
                vertex(i+1,inside,1f);vertex(i,1f,0f);vertex(i+1,1f,0f)
            }
        }
        ellipse(fill,x,y,.50f*width,.50f*height,.55f)
        ellipse(cut,eyeX,eyeY,.30f*width,.14f*height,.59f)
        ellipse(cut,lipX,lipY,.26f*width,.13f*height,.54f)
    }

    companion object {
        fun from(hints:List<FaceHint>,w:Int,h:Int,rect:FloatArray):ProfileSkin? {
            val q=hints.maxByOrNull{it.score}?:return null
            if(q.score !in .70f..1f || q.width<22f || q.height<32f || q.height/q.width !in 1.03f..1.95f)return null
            // Android supplies raw neighbouring grid cells, OpenCV uses NMS.
            if(hints.any{it.score>=max(.70f,q.score-.10f) && hypot(it.x-q.x,it.y-q.y)>.48f*q.width})return null
            val p=q.keypoints?:return null
            if(p.size!=10 || p.any{!it.isFinite()})return null
            val x=q.x/w;val y=q.y/h;val width=q.width/w;val height=q.height/h
            if(x-width/2<rect[0] || x+width/2>rect[2] || y-height/2<rect[1] || y+height/2>rect[3])return null
            val ex=(p[0]+p[2])*.5f;val ey=(p[1]+p[3])*.5f
            val mx=(p[6]+p[8])*.5f;val my=(p[7]+p[9])*.5f
            val side=if(p[4]>q.x)1 else -1
            if((p[4]-q.x)*side/q.width !in .26f.. .62f ||
                (ex-q.x)*side/q.width !in .045f.. .47f ||
                (mx-q.x)*side/q.width !in .03f.. .50f ||
                abs(p[0]-p[2])>.28f*q.width || abs(p[1]-p[3])>.13f*q.height ||
                abs(p[6]-p[8])>.26f*q.width || abs(ex-mx)>.28f*q.width ||
                (q.y-ey)/q.height !in .02f.. .29f || (my-q.y)/q.height !in .08f.. .37f ||
                (my-ey)/q.height !in .24f.. .54f || p[5] !in ey..my)return null
            return ProfileSkin(x,y,width,height,ex/w,ey/h,mx/w,my/h,side)
        }
    }
}

internal class ProfileSearch {
    private var last:ProfileSkin?=null
    private var image:Guide?=null
    private var epoch=-1
    private var seen=-1L
    fun pending(id:Int,time:Long)=last!=null && id==epoch && time-seen in 1..165
    fun clear(){last=null;image=null}
    fun confirm(id:Int,time:Long,frame:Guide,q:ProfileSkin?):ProfileSkin? {
        if(q==null){clear();return null}
        val old=if(pending(id,time))image?.let{last?.follow(it,frame)} else null
        val prior=old?.takeIf{
            q.side==it.side && q.width/it.width in .77f..1.29f && q.height/it.height in .79f..1.24f &&
                abs(q.x-it.x)<.20f*q.width && abs(q.y-it.y)<.16f*q.height
        }
        val next=if(prior!=null)q.blend(prior) else q
        last=next;image=frame;epoch=id;seen=time
        return next.takeIf{prior!=null}
    }
}
