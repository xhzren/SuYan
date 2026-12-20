package cn.lumina.player

import java.nio.ByteBuffer
import kotlin.math.*

/**
 * Screen-space protection for single-app playback. The GPU has classified
 * strokes in the alpha channel of the analysis image. Group them on the
 * small grid (one cell per 3x3 samples), never on the full-size image.
 * Only the display pass reads this field. Detection and registration never see it.
 */
class ScreenGuard(private val width:Int,private val height:Int) {
    private val w=max(1,width/3)
    private val h=max(1,height/3)
    private val cols=IntArray(width){(2*it+1)*w/(2*width)}
    private val rows=IntArray(height){(2*it+1)*h/(2*height)*w}
    private val bytes=ByteArray(width*height*4)
    private val marks=IntArray(w*h)
    private val bars=IntArray(w*h)
    private val rowCounts=IntArray(h)
    private val queue=IntArray(w*h)
    private val distance=IntArray(w*h)
    private var last:Guide?=null
    private var previous:ByteArray?=null
    private var lastTime=0L

    fun reset(){last=null;previous=null}

    fun analyze(pixels:ByteBuffer,time:Long):ByteArray {
        pixels.duplicate().apply{rewind();get(bytes)}
        marks.fill(0);bars.fill(0)
        var i=3
        for(y in 0 until height){
            val row=rows[y]
            for(x in 0 until width){
                val flags=((bytes[i].toInt() and 255)+2) shr 2
                i+=4
                if(flags==0)continue
                val key=row+cols[x]
                if((flags and 16)!=0)bars[key]++
                if((flags and 32)!=0)bars[key]+=64
                // Six bits per count for edge, ridge, outline and vivid fill.
                marks[key]+=(flags and 1)+((flags and 2) shl 5)+((flags and 4) shl 10)+((flags and 8) shl 15)
            }
        }
        val grid=Guide.from(pixels,width,height)
        val prior=last
        val elapsed=time-lastTime
        val history=if(prior!=null && elapsed in 1..240 && !cut(prior,grid))previous else null
        distance.fill(255)
        components()
        // A straight rule may join a large, otherwise rejected component.
        for(y in 0 until h)lines(y*w,1,w)
        for(x in 0 until w)lines(x,w,h)
        spread()
        // New obstacles apply immediately. Open the protected area gradually
        // as a caption leaves, accelerating away from the edge. Do this only
        // once per producer frame, never on a repaint or detector completion.
        val field=ByteArray(w*h)
        for(k in field.indices){
            var d=distance[k]
            if(history!=null){
                val old=history[k].toInt() and 255
                if(old<d)d=min(d,old+max(1,((8+old/2)*elapsed/40).toInt()))
            }
            field[k]=d.toByte()
        }
        lastTime=time
        previous=field
        last=grid
        return field
    }

    private fun cut(a:Guide,b:Guide):Boolean{
        var changed=0
        for(i in a.pixels.indices step 4){
            val diff=(a.pixels[i].toInt() and 255)-(b.pixels[i].toInt() and 255)
            if(abs(diff)>48)changed++
        }
        return changed*12>a.pixels.size
    }

    private fun components(){
        // 8-connected groups include outlines and antialiased corners.
        // Visit each cell at most once. Negate a mark when enqueuing it.
        for(start in marks.indices){
            if(marks[start]<=0)continue
            var left=w;var right=0;var top=h;var bottom=0
            var edges=0;var strokes=0;var outlines=0;var solid=0
            var head=0;var tail=1
            queue[0]=start
            marks[start]=-marks[start]
            while(head<tail){
                val k=queue[head++]
                val y=k/w;val x=k-y*w
                left=min(left,x);right=max(right,x);top=min(top,y);bottom=max(bottom,y)
                val m=-marks[k]
                edges+=m and 63
                strokes+=(m shr 6) and 63
                outlines+=(m shr 12) and 63
                solid+=m shr 18
                for(j in max(0,y-1)..min(h-1,y+1)){
                    for(u in j*w+max(0,x-1)..j*w+min(w-1,x+1)){
                        if(marks[u]>0){
                            marks[u]=-marks[u]
                            queue[tail++]=u
                        }
                    }
                }
            }
            val dx=right-left+1;val dy=bottom-top+1
            val longest=max(dx,dy)
            // A cheek or a strand of hair against a window can contain
            // many high-contrast edges. Require repeated strokes or a dense
            // glyph, and reject tall single edges even with a bright rim.
            val horizontal=dx>=3 && dy>=2 && dx*3>=dy*2
            val text=horizontal && tail>=8 && tail*3>=dx*dy && strokes>=tail
            val glyph=horizontal && tail>=12 && edges>=tail*2 &&
                (tail*3>=dx*dy*2 || (dx>=dy*2 && tail*4>=dx*dy && strokes*4>=tail))
            val symbol=dx>=5 && dy>=5 && tail>=10 && outlines>=tail &&
                ((longest*4<=min(dx,dy)*5 && edges>=tail*2 && tail*2>=dx*dy) ||
                 (longest<=min(dx,dy)*3 && tail*4>=dx*dy && edges>=tail*3 && strokes*2>=tail))
            val icon=solid>=max(10,tail*2) && outlines>=5
            if(!text && !glyph && !symbol && !icon)continue
            if(longest<=11 && min(dx,dy)>=2 && tail>=longest*3/2){
                // Fill small enclosed symbols, including the hole in a glyph.
                for(y in top..bottom)distance.fill(0,y*w+left,y*w+right+1)
            }else{
                // Never turn the bounding box of a long caption, scrolling
                // text or connected scenery into a rectangular face cutout.
                // A loose strand or a shoulder can touch a line of type.
                // Clip sparse extensions above and below its occupied rows.
                if(dx>=12 && dx>=2*dy){
                    rowCounts.fill(0,top,bottom+1)
                    var peak=0
                    for(n in 0 until tail)peak=max(peak,++rowCounts[queue[n]/w])
                    val minimum=max(2,peak/5)
                    while(top<bottom && rowCounts[top]<minimum)top++
                    while(bottom>top && rowCounts[bottom]<minimum)bottom--
                }
                for(n in 0 until tail){
                    val k=queue[n]
                    if(k/w in top..bottom)distance[k]=0
                }
                // Close small holes inside a line of text. Leave gaps between
                // words, and do not span unrelated parts of a large image.
                if(dx>=8 && dy<=10){
                    for(y in top..bottom){
                        var prev=-100
                        for(k in y*w+left..y*w+right)if(distance[k]==0){
                            if(k-prev in 2..5)distance.fill(0,prev+1,k)
                            prev=k
                        }
                    }
                }
            }
        }
    }

    private fun lines(start:Int,step:Int,length:Int){
        // Short horizontal ridges can be eyelashes. A free-standing bar
        // needs a longer uninterrupted run than a group of text strokes.
        val minimum=max(12,length/3)
        var run=0
        for(j in 0 until length){
            val k=start+j*step
            val rule=if(step==1)bars[k] and 63 else bars[k] shr 6
            if(rule>=2){
                run++
                if(run==minimum)for(q in 1 until minimum)distance[k-q*step]=0
                if(run>=minimum)distance[k]=0
            }else run=0
        }
    }

    // Two-pass chamfer distance in eighths of a cell. The shader samples
    // this field at the destination before computing the inverse warp.
    private fun spread(){
        for(y in 0 until h)for(x in 0 until w){
            val k=y*w+x
            var d=distance[k]
            if(x>0)d=min(d,distance[k-1]+8)
            if(y>0){
                d=min(d,distance[k-w]+8)
                if(x>0)d=min(d,distance[k-w-1]+11)
                if(x+1<w)d=min(d,distance[k-w+1]+11)
            }
            distance[k]=d
        }
        for(y in h-1 downTo 0)for(x in w-1 downTo 0){
            val k=y*w+x
            var d=distance[k]
            if(x+1<w)d=min(d,distance[k+1]+8)
            if(y+1<h){
                d=min(d,distance[k+w]+8)
                if(x>0)d=min(d,distance[k+w-1]+11)
                if(x+1<w)d=min(d,distance[k+w+1]+11)
            }
            distance[k]=d
        }
    }
}
