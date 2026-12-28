package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.*

class PlanOptimizerTest{
    private val style=PlanStyle.CAMERA
    private val base=BeautyPlan(style,style.baseline)
    private val good=TrialReading(ViewKind.FRONT,false,.985,.12,.0,.03,.008,.01,.03,false)
    private fun score(r:TrialReading)=TrialScore(listOf(r))

    @Test fun twoSearchesShareABoundedDeterministicRenderCache(){
        val frames=mutableListOf<BeautyPlan>()
        fun run()=PlanOptimizer.search(base,{1234L}){p,n->
            frames+=p
            assertEquals(frames.size,n)
            score(good.copy(lift=.03+abs(p.levels[1]-30)*.002))
        }
        val result=run()
        assertEquals(listOf("贝叶斯","CMA-ES"),result.runs.map{it.name})
        assertEquals(1234L,result.peakBytes)
        assertTrue(result.runs.all{it.renders in 1..8 && it.peakBytes==1234L})
        assertTrue(frames.size<=PlanOptimizer.LIMIT)
        assertEquals(frames.size,1+result.runs.sumOf{it.renders})
        for((i,a) in frames.withIndex())for(b in frames.take(i))
            assertTrue(a.levels.indices.any{abs(a.levels[it]-b.levels[it])>2})
        val best=requireNotNull(result.best)
        assertTrue(best.value>result.initial.value)
        assertTrue(best.plan.levels[1]<base.levels[1])
        assertEquals(style,best.plan.style)
        val first=frames.toList();frames.clear()
        assertEquals(best,run().best)
        assertEquals(first,frames)
    }

    @Test fun manualZerosStayOffEvenAtSearchExtremes(){
        for(style in PlanStyle.entries)for(shift in listOf(-1.0,1.0)){
            val p=BeautyPlan(style,BeautyPlan.limits).edit(1,0).edit(8,0)
            val next=PlanOptimizer.adjust(p,DoubleArray(3){shift})
            assertEquals(0,next.levels[1]);assertEquals(0,next.levels[8])
            assertEquals(p.style,next.style)
            assertTrue(next.levels.indices.all{next.levels[it] in 0..BeautyPlan.limits[it]})
        }
        val zero=base.copy(levels=List(12){0})
        val r=PlanOptimizer.search(zero){_,n->assertEquals(1,n);score(good)}
        assertNull(r.best)
        assertEquals(0,r.runs.sumOf{it.renders})
    }

    @Test fun subtleStylesAndSmallManualEditsKeepTheirCharacter(){
        for(style in PlanStyle.entries){
            val source=BeautyPlan(style,style.baseline).edit(6,1)
            for(dir in listOf(-1.0,1.0)){
                val trial=PlanOptimizer.adjust(source,DoubleArray(3){dir})
                assertEquals(1,trial.levels[6])
                for(i in source.levels.indices)
                    assertTrue(abs(source.levels[i]-trial.levels[i])*2<=source.levels[i])
            }
        }
    }
    @Test fun aBadViewCannotHideInTheAverage(){
        for(bad in listOf(good.copy(similarity=.8),good.copy(contourShift=.07),
            good.copy(detailLoss=.6),good.copy(clipping=.09),good.copy(featureShift=.06))){
            val mixed=TrialScore(List(3){good}+bad)
            assertFalse(mixed.safe)
            assertNull(PlanOptimizer.search(base){_,n->if(n==1)score(good) else mixed}.best)
        }
    }
    @Test fun temporalMetricsDoNotCompareUnrelatedPhotos(){
        val a=good.copy(contourShift=.01,lift=.02)
        val b=good.copy(contourShift=.05,lift=.08)
        val photos=TrialScore(listOf(a,b))
        assertNull(photos.jump);assertNull(photos.flicker)
        assertTrue(photos.safe)
        val movie=TrialScore(listOf(b,a.copy(video=true),b.copy(video=true)))
        assertEquals(.04,movie.jump!!,.0001)
        assertEquals(.06,movie.flicker!!,.0001)
        assertFalse(movie.safe)
        assertNull(TrialScore(listOf(a.copy(video=true),b.copy(video=true,contourShift=null))).jump)
    }
    @Test fun timestampsMustBeContiguousAndContainTheVerifiedCenter(){
        val clip=listOf(0L,41_666L,83_333L,125_000L,166_666L)
        assertEquals(clip.take(3),adjacentTimes(clip,0))
        assertEquals(clip.takeLast(3),adjacentTimes(clip,clip.last()))
        assertEquals(clip.subList(1,4),adjacentTimes(clip,clip[2]))
        assertTrue(adjacentTimes(clip,1).isEmpty())
        assertTrue(adjacentTimes(listOf(0L,150_000L),0).isEmpty())
        assertTrue(adjacentTimes(listOf(0L,0L,1L),0).isEmpty())
        assertTrue(adjacentTimes(listOf(0L),0).isEmpty())
    }
    @Test fun cancellationStopsBeforeAnotherRender(){
        var calls=0
        try{
            PlanOptimizer.search(base){_,_->calls++;Thread.currentThread().interrupt();score(good)}
            fail("search must stop")
        }catch(_:InterruptedException){assertEquals(1,calls)}
        finally{Thread.interrupted()}
    }
    private fun frame(light:Int,texture:Int=0)=ByteBuffer.allocate(128*128*4).apply{
        repeat(128*128){
            val value=light+if((it+it/128)%2==0)texture else -texture
            repeat(3){put(value.toByte())};put(255.toByte())
        }
        rewind()
    }
    private fun face():PhotoFace{
        val xyz=FloatArray(MESH_SIZE*3){.5f}
        xyz[33*3]=.25f;xyz[263*3]=.75f
        return PhotoView(0,0,128,128).project(xyz,128,128)
    }
    @Test fun measuresActualLossClippingAndLowTexture(){
        val raw=frame(180,6)
        val probe=PlanProbe(raw,128,128,face(),false)
        val unchanged=probe.measure(raw,1.0,base)
        assertEquals(.0,unchanged.detailLoss,.0001)
        assertEquals(.0,unchanged.lift,.0001)
        assertFalse(unchanged.delicate)
        val blurred=probe.measure(frame(180),.95,base)
        assertTrue(blurred.detailLoss>.9)
        assertFalse(score(blurred).safe)
        val clipped=probe.measure(frame(254),.94,base)
        assertEquals(1.0,clipped.clipping,.0001)
        val flat=frame(180)
        val soft=PlanProbe(flat,128,128,face(),false).measure(flat,.98,base)
        assertTrue(soft.delicate)
        assertTrue(soft.goal<unchanged.goal)
    }
    @Test fun noImprovementKeepsTheOriginalAndReportsMissingVideo(){
        val unchanged=PlanOptimizer.search(base){_,_->score(good)}
        assertNull(unchanged.best)
        assertTrue(unchanged.report().contains("未验证动态稳定性"))
        assertEquals(base,unchanged.initial.plan)
    }

    @Test fun bothSearchesRespectLockedSlidersIncludingNonzeroLevels(){
        val locked=base.copy(locks=(1 shl 0) or (1 shl 5) or (1 shl 11))
        var trial=0
        PlanOptimizer.search(locked){candidate,_->
            for(i in listOf(0,5,11))assertEquals(locked.levels[i],candidate.levels[i])
            assertEquals(locked.locks,candidate.locks)
            trial++
            score(good)
        }
        assertTrue(trial>1)
        val frozen=base.copy(locks=4095)
        assertEquals(frozen,PlanOptimizer.adjust(frozen,doubleArrayOf(1.0,-1.0,1.0)))
    }

    @Test fun acceptingAndReopeningDoesNotFeedTheWinnerBackIntoSearch(){
        val texture=BeautyPlan(PlanStyle.TEXTURE,PlanStyle.TEXTURE.baseline).withLocks(1)
        fun tune(current:BeautyPlan)=PlanOptimizer.search(current.searchBase()){p,_->
            score(good.copy(lift=.03+abs(p.levels[1]-8)*.003))
        }
        val first=tune(texture)
        val accepted=requireNotNull(first.suggestion())
        assertEquals(texture,accepted.searchBase())
        val key=TrialKey("subject",127,texture,"frames")
        TrialCache.store(key,first)
        assertEquals(accepted,TrialCache.find(key)!!.suggestion())
        repeat(4){
            val again=tune(accepted)
            assertEquals(accepted,again.suggestion())
            val report=again.comparedTo(accepted){error("already scored")}
            assertNull(report.suggestion())
            assertTrue(report.matched)
            val cached=TrialCache.find(key.copy(current=accepted))!!
            assertTrue(cached.cached && cached.matched)
            assertTrue(cached.report().contains("当前已是推荐参数"))
        }
        for(changed in listOf(key.copy(flags=1),key.copy(subject="other"),key.copy(frames="other"),
            key.copy(current=texture.withLocks(0)),key.copy(current=texture.edit(3,0)))){
            assertNull(TrialCache.find(changed))
        }
        val changedSamples=accepted.copy(levels=accepted.edit(3,10).levels)
        val safer=first.comparedTo(changedSamples){score(good.copy(similarity=1.0,lift=.03,detailLoss=.061))}
        assertNull(safer.suggestion())
    }
}
