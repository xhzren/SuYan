package cn.lumina.player

import java.nio.ByteBuffer
import kotlin.math.*

// A small, immutable copy of the image the detector actually saw. Use the
// green channel as a cheap intensity estimate. No pixels are saved to disk.
class Guide private constructor(val w:Int, val h:Int, val pixels:ByteArray,
                                val clearance:ByteArray?=null) {
    internal fun withClearance(field:ByteArray)=Guide(w,h,pixels,field)
    internal fun covered(x:Int,y:Int):Boolean {
        val field=clearance?:return false
        return x in 0 until w && y in 0 until h && (field[y*w+x].toInt() and 255)<=10
    }
    internal fun covered(x:Float,y:Float)=covered((x*w).toInt(),(y*h).toInt())

    companion object {
        fun from(rgba:ByteBuffer,width:Int,height:Int):Guide {
            val w=max(1,width/3);val h=max(1,height/3)
            val a=ByteArray(w*h)
            for(y in 0 until h){
                val row=(((2*y+1)*height)/(2*h))*width
                for(x in 0 until w){
                    val off=(row+(2*x+1)*width/(2*w))*4+1
                    a[y*w+x]=rgba.get(off)
                }
            }
            return Guide(w,h,a)
        }
    }

    // H.264 can change a few sample values even on a still scene. Compare
    // directly to the analyzed image, never to the preceding display frame,
    // so small motions cannot accumulate into an untracked displacement.
    internal fun sameStill(other:Guide):Boolean {
        if(this===other)return true
        if(w!=other.w || h!=other.h)return false
        var budget=pixels.size/12
        for(i in pixels.indices){
            val difference=abs((pixels[i].toInt() and 255)-(other.pixels[i].toInt() and 255))
            budget-=difference
            if(difference>3 || budget<0)return false
        }
        return true
    }

    fun at(x:Int,y:Int)=pixels[y*w+x].toInt() and 255

    fun sample(x:Float,y:Float):Float {
        val i=x.toInt();val j=y.toInt()
        val a=x-i;val b=y-j
        return (at(i,j)*(1-a)+at(i+1,j)*a)*(1-b)+(at(i,j+1)*(1-a)+at(i+1,j+1)*a)*b
    }
}

data class Estimate(val points:FloatArray,val error:Float,val travel:Float)

// Fit a single similarity transform to a sparse face patch. Reproject from the
// last accepted detection, never from an already extrapolated frame. Moving
// everything together prevents an old nose and a new jaw on a rapid zoom.
object Registration {
    fun fit(p:FloatArray,src:Guide,dst:Guide):Estimate? {
        val w=src.w;val h=src.h
        if(w!=dst.w || h!=dst.h || w<10 || h<10)return null
        val cx=p[8]*w-.5f;val cy=p[9]*h-.5f
        val size=hypot((p[468]-p[908])*w,(p[469]-p[909])*h)
        if(size<7f || size>max(w,h)*2)return null
        val x=FloatArray(195);val y=FloatArray(195);val g=IntArray(195)
        var n=0
        // Concentrate the search on internal features. Exclude black bars.
        for(j in -8..6)for(i in -6..6){
            val u=(cx+i*size*.069f).roundToInt()
            val v=(cy+j*size*.069f).roundToInt()
            if(u !in 1 until w-1 || v !in 1 until h-1 || src.at(u,v)<12 || src.covered(u,v))continue
            x[n]=u-cx;y[n]=v-cy;g[n++]=src.at(u,v)
        }
        if(n<32)return null
        var dx=0f;var dy=0f;var scale=1f;var turn=0f
        var best=Float.MAX_VALUE
        fun probe(tx:Float,ty:Float,z:Float,r:Float,fine:Boolean){
            if(z !in .45f..2.1f || abs(r)>.24f)return
            val offsetX=cx+tx;val offsetY=cy+ty
            var e=0f
            val stride=if(fine)1 else 3
            val count=(n+stride-1)/stride
            val limit=best*count
            var k=0
            var cropped=0
            var excluded=0
            while(k<n){
                val u=offsetX+z*x[k]-r*y[k]
                val v=offsetY+z*y[k]+r*x[k]
                // The caption may be new or moving independently. Discard
                // covered pairs on both sides and require enough real support.
                if(dst.clearance!=null && dst.covered((u+.5f).toInt(),(v+.5f).toInt())){
                    excluded++
                    if(excluded*3>count)return
                    k+=stride
                    continue
                }
                val value=when {
                    u<0f || u>=w-1 || v<0f || v>=h-1 -> 0f
                    fine -> dst.sample(u,v)
                    else -> dst.at((u+.5f).toInt(),(v+.5f).toInt()).toFloat()
                }
                // A correct zoom can move a cheek past a pillarbox edge.
                // Require overlap, but do not treat the bars as facial detail.
                if(value<6f){
                    if(++cropped*5>count*2)return
                    e+=8f
                }else e+=min(48f,abs(g[k]-value))
                if(e>=limit)return
                k+=stride
            }
            e=e/(count-excluded) + .32f*(abs(tx)+abs(ty))/size + abs(z-1)*.6f + abs(r)
            if(e<best){dx=tx;dy=ty;scale=z;turn=r;best=e}
        }
        probe(0f,0f,1f,0f,true)
        // With too few unmasked correspondences, do not search for a
        // different face in a neighbouring unoccluded part of the image.
        if(dst.clearance!=null && best==Float.MAX_VALUE)return null
        if(best<1.6f)return Estimate(p,best,0f)
        val initial=best
        if(initial>7f){
            best=Float.MAX_VALUE
            val step=max(1f,.057f*size)
            // Always include identity and both directions of zoom.
            for(k in -4..5)for(i in -3..3)for(j in -3..3){
                probe(i*step,j*step,1f+k*.105f,0f,false)
            }
        }
        val sx=dx;val sy=dy;val sz=scale
        best=initial;dx=0f;dy=0f;scale=1f
        probe(sx,sy,sz,0f,true)
        var step=if(initial>7f)max(.65f,size*.029f) else max(.35f,min(1.4f,size*.015f))
        repeat(5){
            val bx=dx;val by=dy;val bz=scale
            val ds=step/size*1.9f
            for(i in -1..1)for(j in -1..1)for(k in -1..1)
                probe(bx+i*step,by+j*step,bz+k*ds,turn,true)
            val r=turn
            probe(dx,dy,scale,r-ds,true);probe(dx,dy,scale,r+ds,true)
            step*=.5f
        }
        val travel=max(hypot(dx,dy)/size,max(abs(scale-1),abs(turn))*.6f)
        if(travel<.001f || initial-best<.38f)return Estimate(p,initial,0f)
        val a=FloatArray(p.size)
        for(i in p.indices step 2){
            val px=p[i]*w-.5f-cx;val py=p[i+1]*h-.5f-cy
            a[i]=(cx+.5f+dx+scale*px-turn*py)/w
            a[i+1]=(cy+.5f+dy+turn*px+scale*py)/h
        }
        return Estimate(a,best,travel)
    }
}
