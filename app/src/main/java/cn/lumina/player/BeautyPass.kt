package cn.lumina.player

import android.content.res.AssetManager
import android.opengl.GLES30.*
import kotlin.math.*

// Shared by playback, split previews and offline trials. All resources belong
// to the calling GL context. The caller owns the frame pool and resizes it.
internal class BeautyPass(assets:AssetManager,private val quad:Quad,private val copy:Pass,
                          private val face:FaceMesh){
    private val shrink=Pass(assets,"DOWN_FRAG")
    private val whitenField=Pass(assets,"WHITEN_FIELD")
    // Independent of frame size. Bake once for this context, including
    // offline trials which resize their other framebuffers between photos.
    private val whitenLut=Frame(33*33,33).also{target->
        val bake=Pass(assets,"WHITEN_LUT")
        bake.begin(target);quad.draw();bake.free()
    }
    private val box=Pass(assets,"BOX_FRAG")
    private val coeff=Pass(assets,"AB_FRAG")
    private val pores=Pass(assets,"NEIGHBOURS")
    private val mask=Pass(assets,"MASK_FRAG")
    private val support=Pass(assets,"SKIN_SUPPORT")
    private val beauty=Pass(assets,"FINAL_FRAG")
    private lateinit var tmp:Frame
    private lateinit var warm:Frame
    private lateinit var warmX:Frame
    private lateinit var aux:Frame
    private lateinit var coverage:Frame
    private lateinit var horizontal:Frame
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
        // Fixed screen-space radius. Do not let a moving jaw resize the
        // colour neighbourhood. Keep the two small targets in the GL pool.
        val scale=min(1f,min(36f/min(x,y),120f/max(x,y)))
        warm=frame(max(1,(x*scale).roundToInt()),max(1,(y*scale).roundToInt()),false)
        warmX=frame(warm.w,warm.h,false)
        matte=frame(x,y,false)
        coverage=frame((x+1)/2,(y+1)/2,false)
        horizontal=frame(coverage.w,coverage.h,false)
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
    fun paint(o:Frame,c:Controls,valid:Boolean,raw:Frame,skin:SkinMatte?,extra:SkinMatte?,time:Long,
              diagnostics:Boolean=false,white:WhiteFrame?=null){
        val w=raw.w;val h=raw.h
        val p=c.effective
        // An independently verified patch permits only colour on this frame.
        // Never draw a stale mesh or reuse a previous output texture.
        val colourOnly=!valid && (white?.gain?:0f)>0f && p.light>0f
        if((!valid && !colourOnly) || !c.on || c.amount==0){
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
        if(p.light>0f){
            whitenField.begin(warm);whitenField.sampler("uSrc",0,tmp.tex)
            whitenField.v("uStep",1f/(3*warm.w),1f/(3*warm.h));quad.draw()
            blur(warm,warmX,1f/warm.w,0f);blur(warmX,warm,0f,1f/warm.h)
        }
        fun beginColour()=with(beauty){
            begin(o)
            sampler("uSrc",0,raw.tex)
            sampler("uWarm",8,warm.tex)
            sampler("uWhitenLut",9,whitenLut.tex)
            val tone=Whitening.from(face.enhancements)
            i("uWhitenTone",tone.code)
            f("uChromaMix",if(tone==Whitening.LEGACY)0f else .78f)
            val primary=white?.first?:skin.whiteHint(time)
            val secondary=white?.second?:extra.whiteHint(time)
            glUniform4f(get("uComplexion"),primary.hue,primary.confidence,
                secondary.hue,secondary.confidence)
            glUniform4fv(get("uContent"),1,face.content,0)
            v("uSrcSize",w.toFloat(),h.toFloat());v("uOutTexel",1f/w,1f/h)
            f("uWhiten",p.light*(white?.gain?:1f))
            i("uFaceCount",face.nf)
            i("uVerifiedPatch",if(colourOnly)1 else 0)
            i("uWhiteningOnly",if(p.whiteningOnly || colourOnly)1 else 0)
        }
        if(colourOnly){
            beginColour()
            beauty.f("uOtherWeight",0f)
            quad.draw()
            return
        }
        blur(tmp,aux,step*dx,0f);blur(aux,mean,0f,step*dy)
        coeff.begin(tmp);coeff.sampler("uMean",0,mean.tex);coeff.f("uEps",.0014f+.0050f*p.smooth*p.smooth);quad.draw()
        blur(tmp,aux,step*dx,0f);blur(aux,ab,0f,step*dy)
        // Filter only the weight of broad colour changes. Half analysis
        // resolution keeps the wide kernel inexpensive and its taps close.
        mask.begin(matte);quad.mask(face)
        val featherStep=face.faceHeight*.115f/6f
        with(support){
            begin(coverage);sampler("uMask",0,matte.tex)
            sampler("uFirst",1,roleTexture);uploadSkin(skin)
            sampler("uSecond",2,extraTexture);uploadExtra(extra)
            v("uSrcSize",w.toFloat(),h.toFloat())
            v("uSpans",if(skin!=null)face.features[7] else 0f,
                if(extra!=null)face.features[15] else 0f)
            glUniform4fv(get("uEyes[0]"),1,face.pose,0)
            glUniform4fv(get("uEyes[1]"),1,face.pose,16)
            quad.draw()
        }
        blur(coverage,horizontal,featherStep/w,0f);blur(horizontal,coverage,0f,featherStep/h)
        // Reuse the intermediate texture after the last guided filter pass.
        pores.begin(tmp);pores.sampler("uSrc",0,raw.tex)
        val radius=(face.faceHeight*.015f).coerceIn(2.8f,22f)
        pores.v("uRadius",radius/w,radius/h);quad.draw()
        with(beauty){
            beginColour()
            sampler("uMean",1,mean.tex)
            sampler("uAB",2,ab.tex);sampler("uMask",3,matte.tex);sampler("uFine",4,tmp.tex)
            sampler("uSupport",7,coverage.tex)
            sampler("uRoleSkin",5,roleTexture)
            v("uRole",face.roleScale,skin?.weightAt(time)?:0f)
            glUniform4fv(get("uOtherFace"),1,face.otherFace,0)
            f("uOtherWeight",face.otherFace[4])
            sampler("uExtraSkin",6,extraTexture)
            glUniform4f(get("uSkin"),face.features[7],skin?.weightAt(time)?:0f,
                face.features[15],extra?.weightAt(time)?:0f)
            for(j in 0 until face.nf*4){
                val source=if(j<4)skin else extra
                occlusion[j]=source?.occlusion(j%4,time)?:0f
            }
            glUniform4fv(get("uOcclusion[0]"),face.nf,occlusion,0)
            f("uSmooth",p.smooth);f("uRuddy",p.blush);f("uLip",p.lips)
            f("uSharpen",p.detail)
            i("uEyeStyle",p.eye.code)
            i("uLipStyle",p.makeup.lip.code)
            i("uBlushStyle",p.makeup.blush.code)
            i("uContourStyle",p.makeup.contour.code)
            i("uExtended",if(p.extended)1 else 0)
            i("uEnhance",face.enhancements)
            glUniform4fv(get("uAdaptive[0]"),face.nf*2,face.adaptive,0)
            glUniform4fv(get("uLowerFace[0]"),face.nf,face.lowerFace,0)
            glUniform4fv(get("uAdjust[0]"),6,p.uniforms,0)
            glUniform4fv(get("uFeatures[0]"),face.nf*2,face.features,0)
            glUniform4fv(get("uEyes[0]"),face.nf*2,face.eyes,0)
            if(p.eye.followsLids)glUniform4fv(get("uLids[0]"),face.nf*2,face.lids,0)
            glUniform4fv(get("uPose[0]"),face.nf*4,face.pose,0)
            quad.draw()
        }
    }
}
