package cn.lumina.player

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class ProfileMotionTest {
    private val w=300
    private val h=300
    private fun image(yOffset:Int=0,blank:Boolean=false):Guide {
        val pixels=direct(w*h*4)
        for(y in 0 until h)for(x in 0 until w){
            val v=y-yOffset
            val green=if(blank)0 else (120+32*sin(.13*x)+26*cos(.097*v)+25*sin(.12*(x+v))).toInt()
            pixels.put(4*(y*w+x)+1,green.toByte())
        }
        return Guide.from(pixels,w,h)
    }
    private fun face(nose:Float=42f):FloatArray {
        val p=FloatArray(956){.5f}
        fun pt(i:Int,x:Float,y:Float){
            p[i*2]+=x/w;p[i*2+1]+=y/h
        }
        pt(234,-56f,0f);pt(454,56f,0f)
        pt(10,0f,-70f);pt(152,0f,70f)
        pt(33,-32f,-20f);pt(263,32f,-20f)
        pt(4,nose,0f)
        return p
    }
    private fun start(live:Boolean,front:Boolean=false):Tracking {
        val filter=Tracking(live)
        val p=if(front)face(0f) else face()
        for(t in listOf(0L,33L)){
            val sample=Sample(1,t,listOf(p),guide=image())
            assertEquals(1,filter.resolve(sample,t,w,h,sample.guide).size)
        }
        return filter
    }

    @Test fun visibleProfileCanOutlastTheShortFadeButNotTheHardLimit(){
        for(live in listOf(false,true)){
            val filter=start(live)
            var detail=1f
            for(i in 1..12){
                val time=33L+66L*i
                val s=Sample(1,time,emptyList(),guide=image(3*i))
                val a=filter.resolve(s,time,w,h,s.guide).single()
                assertEquals(150f+3*i,a.p[9]*h,2f)
                assertEquals(112f,(a.p[908]-a.p[468])*w,.01f)
                assertEquals(1f,a.strength,0f)
                assertTrue(a.detail<=detail)
                detail=a.detail
                val b=filter.resolve(s,time,w,h,s.guide).single()
                assertArrayEquals(a.p,b.p,0f)
                assertEquals(detail,b.detail,0f)
            }
            assertEquals(0f,detail,0f)
            for(i in 13..21){
                val time=33L+66L*i
                val s=Sample(1,time,emptyList(),guide=image(36))
                val visible=filter.resolve(s,time,w,h,s.guide)
                if(i==21)assertTrue(visible.isEmpty())
            }
        }
    }

    @Test fun unsupportedOrUnconfirmedTracksCannotStartAnExtension(){
        for(front in listOf(true,false)){
            val filter=if(front)start(true,front=true) else Tracking(true)
            val first=Sample(1,66L,listOf(if(front)face(0f) else face()),guide=image())
            filter.resolve(first,66,w,h,first.guide)
            for(i in 1..7){
                val time=66L+66L*i
                val s=Sample(1,time,emptyList(),guide=image())
                val visible=filter.resolve(s,time,w,h,s.guide)
                if(i==7)assertTrue(visible.isEmpty())
            }
        }
    }

    @Test fun confirmedCutAndSeekDiscardTheBridge(){
        for(live in listOf(false,true))for(seek in listOf(false,true)){
            val q=start(live)
            val missing=Sample(1,100,emptyList(),guide=image(3))
            assertEquals(1,q.resolve(missing,100,w,h,missing.guide).size)
            val cut=Sample(if(seek)2 else 1,166,emptyList(),guide=image(3,blank=!seek))
            assertTrue(q.resolve(cut,166,w,h,cut.guide).isEmpty())
            assertTrue(q.resolve(cut.copy(time=232),232,w,h,missing.guide).isEmpty())
        }
    }

    @Test fun singleContradictoryDetectionDoesNotJumpToAFrontalMask(){
        val q=start(true)
        val missing=Sample(1,100,emptyList(),guide=image())
        val before=q.resolve(missing,100,w,h,missing.guide).single()
        val outlier=missing.copy(time=166,faces=listOf(face(0f)))
        val after=q.resolve(outlier,166,w,h,outlier.guide).single()
        assertSame(before.identity,after.identity)
        assertEquals(before.p[8],after.p[8],.0001f)
        assertTrue(after.detail<=before.detail)
        val back=q.resolve(outlier.copy(time=232,faces=listOf(face())),232,w,h,outlier.guide).single()
        assertTrue(back.detail>after.detail)
    }

    @Test fun onlyTheResidualOfASupportedSideTurnIsDamped(){
        val predicted=face()
        val raw=predicted.copyOf().apply{this[468]+=.05f;this[26]+=.05f}
        val a=raw.copyOf()
        val fit=Estimate(predicted,3f,.02f)
        ProfileMotion.stabilize(a,fit,1f,33)
        assertTrue(a[468]>predicted[468] && a[468]<raw[468])
        assertTrue(a[26]-predicted[26]>a[468]-predicted[468])
        for(test in listOf(fit.copy(error=24f),fit.copy(travel=.30f))){
            val b=raw.copyOf()
            ProfileMotion.stabilize(b,test,1f,33)
            assertArrayEquals(raw,b,0f)
        }
    }
}
