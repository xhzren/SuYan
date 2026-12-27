package cn.lumina.player

import android.content.res.AssetManager
import android.graphics.*
import android.opengl.GLES30.*
import android.opengl.GLUtils
import kotlin.math.*

// GL thread only. Composite on the display framebuffer, never into the
// decoded frames, beauty history, analysis image or interpolation inputs.
internal class DebugRenderer(assets:AssetManager,private val density:Float){
    private val pass=Pass(assets,"DEBUG")
    private val vertices=direct(4096*5*4).asFloatBuffer()
    private val vbo=IntArray(1).also{glGenBuffers(1,it,0)}
    private val nose=intArrayOf(168,6,197,195,5,4,1,2)
    private val textTexture=texture()
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG)
    private var bitmap:Bitmap?=null
    private var lastTime=-1L
    private var lastOptions:DebugOptions?=null
    private var lastStatus=-1
    private var automaticCorner=0

    fun release(){
        glDeleteBuffers(1,vbo,0)
        glDeleteTextures(1,intArrayOf(textTexture),0)
        pass.free()
        bitmap?.recycle()
    }
    private fun vertex(x:Float,y:Float,d:Diagnostic){
        val color=d.color
        vertices.put(x).put(y).put(Color.red(color)/255f).put(Color.green(color)/255f).put(Color.blue(color)/255f)
    }
    private fun line(x:Float,y:Float,u:Float,v:Float,d:Diagnostic){
        vertex(x,y,d);vertex(u,v,d)
    }
    private fun path(p:FloatArray,indices:IntArray,d:Diagnostic,loop:Boolean=true){
        if(p.size<936)return
        for(j in (if(loop)0 else 1) until indices.size){
            val a=indices[if(j==0)indices.lastIndex else j-1]*2
            val b=indices[j]*2
            line(p[a],p[a+1],p[b],p[b+1],d)
        }
    }
    private fun geometry(options:DebugOptions,r:DebugReport){
        vertices.clear()
        if(Diagnostic.CAPTURE in options && r.count>0){
            val s=r.sample
            if(s?.match!=null)s.match.captured?.let{path(it,contour,Diagnostic.CAPTURE)}
            else s?.faces?.forEach{path(it,contour,Diagnostic.CAPTURE)}
        }
        val mesh=r.faces
        for(i in 0 until r.count){
            val p=mesh.visibleTracks[i]?.p?:continue
            if(Diagnostic.OUTLINE in options)path(p,contour,Diagnostic.OUTLINE)
            if(Diagnostic.FEATURES in options){
                for(loop in mesh.eyeLoops)path(p,loop,Diagnostic.FEATURES)
                for(loop in mesh.brows)path(p,loop,Diagnostic.FEATURES)
                path(p,mesh.mouth,Diagnostic.FEATURES)
                path(p,nose,Diagnostic.FEATURES,false)
            }
            if(Diagnostic.BOUNDS in options){
                val (x,y,u,v)=FaceBounds.from(p)
                line(x,y,u,y,Diagnostic.BOUNDS);line(u,y,u,v,Diagnostic.BOUNDS)
                line(u,v,x,v,Diagnostic.BOUNDS);line(x,v,x,y,Diagnostic.BOUNDS)
            }
            if(Diagnostic.AXES in options){
                line(p[66],p[67],p[526],p[527],Diagnostic.AXES)
                line(p[20],p[21],p[304],p[305],Diagnostic.AXES)
            }
        }
        val lines=vertices.position()/5
        if(Diagnostic.POINTS in options)for(i in 0 until r.count){
            val p=mesh.visibleTracks[i]?.p?:continue
            for(j in 0 until min(p.size,956) step 2)vertex(p[j],p[j+1],Diagnostic.POINTS)
        }
        if(vertices.position()==0)return
        vertices.flip()
        val points=vertices.remaining()/5-lines
        glBindBuffer(GL_ARRAY_BUFFER,vbo[0])
        glBufferData(GL_ARRAY_BUFFER,vertices.remaining()*4,vertices,GL_STREAM_DRAW)
        glVertexAttribPointer(0,2,GL_FLOAT,false,20,0)
        glEnableVertexAttribArray(1)
        glVertexAttribPointer(1,3,GL_FLOAT,false,20,8)
        try{
            if(lines>0){
                pass.i("uMode",1)
                glLineWidth(max(1f,1.2f*density))
                glDrawArrays(GL_LINES,0,lines)
            }
            if(points>0){
                pass.i("uMode",2)
                pass.f("uSize",max(2.5f,2.4f*density))
                glDrawArrays(GL_POINTS,lines,points)
            }
        }finally{
            glLineWidth(1f)
            glDisableVertexAttribArray(1)
        }
    }
    private fun layers(o:DebugOptions,r:DebugReport,frame:Frame,mask:Frame,role:Int,quad:Quad,raw:Int,split:Float,extra:Int,second:SkinMatte?){
        if(r.count==0)return
        var flags=0
        if(Diagnostic.MASK in o)flags=flags or 1
        if(Diagnostic.SKIN in o && r.skin!=null)flags=flags or 2
        if(Diagnostic.EDGES in o)flags=flags or 4
        if(flags==0 && (Diagnostic.SKIN !in o || second==null))return
        pass.i("uMode",3);pass.i("uLayers",flags)
        pass.sampler("uMask",0,mask.tex);pass.sampler("uFrame",1,frame.tex)
        pass.sampler("uSkin",2,role)
        pass.sampler("uOriginal",4,raw)
        pass.f("uSplit",split)
        pass.v("uResolution",r.width.toFloat(),r.height.toFloat())
        glUniform4fv(pass["uOrigin"],1,r.faces.pose,0)
        pass.v("uRole",r.faces.features[7],r.skin?.weightAt(r.target)?:0f)
        if(flags!=0)quad.draw()
        if(Diagnostic.SKIN in o && r.count>1 && second!=null){
            pass.i("uLayers",2)
            pass.sampler("uSkin",2,extra)
            glUniform4fv(pass["uOrigin"],1,r.faces.pose,16)
            pass.v("uRole",r.faces.features[15],second.weightAt(r.target))
            quad.draw()
        }
    }
    private fun updateText(o:DebugOptions,r:DebugReport,now:Long){
        val lines=r.lines(o)
        // Fixed logical width avoids layout jumps as digits change.
        val width=476;val height=28+lines.size*34
        val old=bitmap
        val image=if(old!=null && old.height==height)old else {
            old?.recycle()
            Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).also{bitmap=it}
        }
        image.eraseColor(Color.TRANSPARENT)
        val c=Canvas(image)
        brush.color=0xd410101c.toInt()
        c.drawRoundRect(0f,0f,width.toFloat(),height.toFloat(),22f,22f,brush)
        brush.color=0xff65f8d4.toInt()
        c.drawRoundRect(0f,20f,5f,height-20f,2f,2f,brush)
        brush.textSize=23f
        for((i,s) in lines.withIndex()){
            brush.color=if(i==0)0xff99ffea.toInt() else Color.WHITE
            brush.textScaleX=1f
            brush.textScaleX=min(1f,(width-42f)/max(1f,brush.measureText(s)))
            c.drawText(s,22f,39f+i*34f,brush)
        }
        if(old===image)GLUtils.texSubImage2D(GL_TEXTURE_2D,0,0,0,image)
        else GLUtils.texImage2D(GL_TEXTURE_2D,0,image,0)
        lastTime=now
    }
    @JvmOverloads fun draw(o:DebugOptions,r:DebugReport,area:Crop,quad:Quad,frame:Frame,mask:Frame,role:Int,
             screenW:Int,screenH:Int,inset:Int,now:Long,refresh:Boolean,raw:Int=frame.tex,split:Float=-1f,
             extra:Int=role,second:SkinMatte?=null){
        pass.begin()
        glBlendFunc(GL_ONE,GL_ONE_MINUS_SRC_ALPHA)
        glEnable(GL_BLEND)
        try{
            if(o.graphics){
                glUniform4f(pass["uWindow"],area.u,area.v,area.du,area.dv)
                layers(o,r,frame,mask,role,quad,raw,split,extra,second)
                geometry(o,r)
            }
            if(o.text){
                pass.i("uMode",0)
                pass.sampler("uText",3,textTexture)
                val status=r.count*16+(if(r.playing)1 else 0)+(if(r.selected)2 else 0)+
                    (if(r.sample?.match?.token!=null)4 else 0)+(if(r.beauty)8 else 0)
                if(refresh || !r.playing || o!=lastOptions || status!=lastStatus || now-lastTime>=125){
                    updateText(o,r,now)
                    lastStatus=status
                }
                val image=bitmap?:return
                val room=max(1,screenH-inset)
                val margin=min((8*density).roundToInt(),min(screenW,room)/6)
                val gap=min((58*density).roundToInt(),max(margin,(room-image.height*density/2).toInt()/2))
                val scale=minOf(density/2,(screenW-2f*margin)/image.width,(room-gap-margin).toFloat()/image.height)
                val w=max(1,(image.width*scale).roundToInt());val h=max(1,(image.height*scale).roundToInt())
                if(o.corner==0 && r.count>0){
                    val bounds=(0 until r.count).mapNotNull{r.faces.visibleTracks[it]?.let{t->FaceBounds.from(t.p)}}
                    automaticCorner=clearCorner(automaticCorner,screenW,room,w,h,margin,gap,area,bounds)
                }
                val corner=if(o.corner==0)automaticCorner else o.corner-1
                val left=if(corner%2==0)margin else screenW-w-margin
                val top=if(corner<2)gap else room-gap-h
                glViewport(left,screenH-top-h,w,h)
                quad.draw()
            }
            lastOptions=o
        }finally{
            glDisable(GL_BLEND)
            glViewport(area.left,screenH-area.top-area.height,area.width,area.height)
        }
    }
}
