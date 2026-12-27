package cn.lumina.player

import android.content.res.AssetManager
import android.opengl.GLES30.*
import kotlin.math.*

// Shared by playback, split previews and offline trials. All resources belong
// to the calling GL context. The caller owns the frame pool and resizes it.
internal class BeautyPass(assets:AssetManager,private val quad:Quad,private val copy:Pass,
                          private val face:FaceMesh){
    private val shrink=Pass(assets,"DOWN_FRAG")
    private val box=Pass(assets,"BOX_FRAG")
    private val coeff=Pass(assets,"AB_FRAG")
    private val pores=Pass(assets,"NEIGHBOURS")
    private val mask=Pass(assets,"MASK_FRAG")
    private val beauty=Pass(assets,"FINAL_FRAG")
    private lateinit var tmp:Frame
    private lateinit var aux:Frame
    private lateinit var mean:Frame
    private lateinit var ab:Frame
    lateinit var matte:Frame
        private set
    private fun skinTexture()=texture().also{
        glTexImage2D(GL_TEXTURE_2D,0,GL_R8,256,256,0,GL_RED,GL_UNSIGNED_BYTE,null)
    }
    private val occlusion=FloatArray(8)
    val roleTexture=skinTexture()
    val extraTexture=skinTexture()
    var uploaded:SkinMatte?=null
    var uploadedExtra:SkinMatte?=null
        private set

    fun resize(x:Int,y:Int,frame:(Int,Int,Boolean)->Frame){
        val fp=glGetString(GL_EXTENSIONS)?.contains("color_buffer_half_float")==true ||
                glGetString(GL_EXTENSIONS)?.contains("color_buffer_float")==true
        tmp=frame(x,y,fp);aux=frame(x,y,fp);mean=frame(x,y,fp);ab=frame(x,y,fp)
        matte=frame(x,y,false)
    }
    private fun uploadSkin(skin:SkinMatte?){
        if(skin!=null && skin!==uploaded){
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,256,256,GL_RED,GL_UNSIGNED_BYTE,skin.bytes.duplicate())
        }
        uploaded=skin
    }
    private fun uploadExtra(extra:SkinMatte?){
        if(extra!=null && extra!==uploadedExtra){
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,256,256,GL_RED,GL_UNSIGNED_BYTE,extra.bytes.duplicate())
        }
        uploadedExtra=extra
    }
    fun paint(o:Frame,c:Controls,valid:Boolean,raw:Frame,skin:SkinMatte?,extra:SkinMatte?,time:Long,diagnostics:Boolean=false){
        val w=raw.w;val h=raw.h
        val p=c.effective
        if(!valid || !c.on || c.amount==0){
            if(valid && diagnostics){
                mask.begin(matte);quad.mask(face)
                glActiveTexture(GL_TEXTURE5);glBindTexture(GL_TEXTURE_2D,roleTexture)
                uploadSkin(skin)
                glActiveTexture(GL_TEXTURE6);glBindTexture(GL_TEXTURE_2D,extraTexture)
                uploadExtra(extra)
            }
            copy.begin(o);copy.sampler("uSrc",0,raw.tex);quad.draw()
            return
        }
        val dx=1f/mean.w;val dy=1f/mean.h
        val step=max(.35f,(face.faceHeight*.035f).coerceIn(4f,48f)*mean.w/w/6f)
        fun blur(src:Frame,dest:Frame,x:Float,y:Float) {
            box.begin(dest);box.sampler("uTex",0,src.tex)
            box.v("uDir",x,y);quad.draw()
        }
        shrink.begin(tmp);shrink.sampler("uSrc",0,raw.tex);shrink.v("uStep",dx/3,dy/3);quad.draw()
        blur(tmp,aux,step*dx,0f);blur(aux,mean,0f,step*dy)
        coeff.begin(tmp);coeff.sampler("uMean",0,mean.tex);coeff.f("uEps",.0014f+.0050f*p.smooth*p.smooth);quad.draw()
        blur(tmp,aux,step*dx,0f);blur(aux,ab,0f,step*dy)
        // Reuse the intermediate texture after the last guided filter pass.
        pores.begin(tmp);pores.sampler("uSrc",0,raw.tex)
        val radius=(face.faceHeight*.015f).coerceIn(2.8f,22f)
        pores.v("uRadius",radius/w,radius/h);quad.draw()
        mask.begin(matte);quad.mask(face)
        with(beauty){
            begin(o)
            sampler("uSrc",0,raw.tex);sampler("uMean",1,mean.tex)
            sampler("uAB",2,ab.tex);sampler("uMask",3,matte.tex);sampler("uFine",4,tmp.tex)
            sampler("uRoleSkin",5,roleTexture)
            uploadSkin(skin)
            v("uRole",face.roleScale,skin?.weightAt(time)?:0f)
            sampler("uExtraSkin",6,extraTexture)
            uploadExtra(extra)
            glUniform4f(get("uSkin"),face.features[7],skin?.weightAt(time)?:0f,
                face.features[15],extra?.weightAt(time)?:0f)
            for(j in 0 until face.nf*4){
                val source=if(j<4)skin else extra
                occlusion[j]=source?.occlusion(j%4,time)?:0f
            }
            glUniform4fv(get("uOcclusion[0]"),face.nf,occlusion,0)
            glUniform4fv(get("uContent"),1,face.content,0)
            v("uSrcSize",w.toFloat(),h.toFloat());v("uOutTexel",1f/w,1f/h)
            f("uSmooth",p.smooth);f("uWhiten",p.light);f("uRuddy",p.blush);f("uLip",p.lips)
            f("uSharpen",p.detail)
            i("uEyeStyle",p.eye.code)
            i("uLipStyle",p.makeup.lip.code)
            i("uBlushStyle",p.makeup.blush.code)
            i("uContourStyle",p.makeup.contour.code)
            i("uExtended",if(p.extended)1 else 0)
            i("uEnhance",face.enhancements)
            glUniform4fv(get("uAdaptive[0]"),face.nf*2,face.adaptive,0)
            glUniform4fv(get("uAdjust[0]"),6,p.uniforms,0)
            glUniform4fv(get("uFeatures[0]"),face.nf*2,face.features,0)
            i("uFaceCount",face.nf)
            glUniform4fv(get("uEyes[0]"),face.nf*2,face.eyes,0)
            if(p.eye.followsLids)glUniform4fv(get("uLids[0]"),face.nf*2,face.lids,0)
            glUniform4fv(get("uPose[0]"),face.nf*4,face.pose,0)
            quad.draw()
        }
    }
}
