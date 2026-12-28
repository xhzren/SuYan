package cn.lumina.player

import java.util.Random
import kotlin.math.*

internal data class TrialResult(val plan:BeautyPlan,val score:TrialScore,val value:Double){
    fun improves(initial:TrialResult):Boolean{
        val s=score;val old=initial.score
        return s.safe && value>initial.value+.10 && s.identity>=old.identity-.012 &&
            s.clipping<=old.clipping+.005 && s.loss<=max(.22,old.loss+.03) &&
            (s.jump?:0.0)<=(old.jump?:0.0)+.007 && (s.flicker?:0.0)<=(old.flicker?:0.0)+.005
    }
}
internal data class SearchRun(val name:String,val best:TrialResult?,val renders:Int,val ms:Long,val peakBytes:Long)
internal data class PlanResult(val initial:TrialResult,val best:TrialResult?,val runs:List<SearchRun>,
                               val ms:Long,val peakBytes:Long,val cached:Boolean=false,val matched:Boolean=false){
    fun asMatched()=copy(initial=requireNotNull(best),best=null,matched=true)
    // Rank against the fixed origin, but never offer a regression against
    // what the user is actually wearing after a change of source or settings.
    fun comparedTo(current:BeautyPlan,measure:()->TrialScore):PlanResult{
        require(current.searchBase()==initial.plan)
        if(current.levels==initial.plan.levels)return this
        if(best!=null && current.levels==best.plan.levels)
            return asMatched()
        val score=measure()
        val actual=TrialResult(current,score,score.value(current,initial.plan))
        return copy(initial=actual,best=best?.takeIf{it.improves(actual)})
    }
    fun suggestion()=best?.plan?.copy(tunedFrom=initial.plan.searchBase().levels)
}

private typealias Point=DoubleArray

// Three bounded directions preserve the makeup, finish and relative style.
// Never turn on an effect that was manually set to zero.
internal object PlanOptimizer{
    const val BUDGET=8
    const val LIMIT=1+2*BUDGET
    fun adjust(base:BeautyPlan,x:DoubleArray):BeautyPlan{
        val delta=doubleArrayOf(16*x[0],14*x[1],4*x[1],-7*x[0],7*x[1],6*x[0],
            12*x[2],8*x[2],8*x[2],9*x[2],4*x[2],5*x[2])
        return base.copy(levels=base.levels.mapIndexed{i,n->
            // Absolute deltas alone can almost erase a subtle look or
            // amplify a one-point manual correction into a visible warp.
            val limit=if(base.locked(i))0 else n/2
            (n+delta[i].roundToInt().coerceIn(-limit,limit)).coerceAtMost(BeautyPlan.limits[i])
        })
    }
    private fun near(a:BeautyPlan,b:BeautyPlan)=a.levels.indices.all{abs(a.levels[it]-b.levels[it])<=2}

    fun search(base:BeautyPlan,bytes:()->Long={0L},evaluate:(BeautyPlan,Int)->TrialScore):PlanResult{
        val started=System.nanoTime()
        val results=mutableListOf<TrialResult>()
        var peak=0L
        fun trial(plan:BeautyPlan):TrialResult{
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            results.firstOrNull{near(it.plan,plan)}?.let{return it}
            val score=evaluate(plan,results.size+1)
            peak=max(peak,bytes())
            return TrialResult(plan,score,score.value(plan,base)).also{results+=it}
        }
        val initial=trial(base)
        fun run(name:String,method:(Double,(Point)->Double)->Unit):SearchRun{
            val start=System.nanoTime()
            val count=results.size
            var high=bytes()
            var best:TrialResult?=null
            method(initial.value){point->
                val r=trial(adjust(base,point))
                high=max(high,bytes())
                if(r.improves(initial) && r.value>(best?.value?:initial.value))best=r
                r.value
            }
            return SearchRun(name,best,results.size-count,(System.nanoTime()-start)/1_000_000,high)
        }
        val runs=listOf(run("贝叶斯",::bayes),run("CMA-ES",::evolution))
        return PlanResult(initial,runs.mapNotNull{it.best}.maxByOrNull{it.value},runs,
            (System.nanoTime()-started)/1_000_000,max(peak,runs.maxOf{it.peakBytes}))
    }

    // Gaussian process with RBF covariance and upper confidence bound.
    // A fixed grid and small observation budget keep the solve predictable.
    private fun bayes(initial:Double,probe:(Point)->Double){
        val samples=mutableListOf(Point(3))
        val values=mutableListOf(0.0)
        val grid=mutableListOf<Point>()
        for(i in -2..2)for(j in -2..2)for(k in -2..2)grid+=doubleArrayOf(i*.5,j*.5,k*.5)
        fun kernel(a:Point,b:Point)=exp(-a.indices.sumOf{(a[it]-b[it]).pow(2)}/1.28)
        repeat(BUDGET){
            val n=samples.size
            val l=Array(n){Point(n)}
            for(i in 0 until n)for(j in 0..i){
                val r=kernel(samples[i],samples[j])-(0 until j).sumOf{l[i][it]*l[j][it]}
                l[i][j]=if(i==j)sqrt(r+.001) else r/l[j][j]
            }
            fun solve(v:Point):Point{
                for(i in v.indices)v[i]=(v[i]-(0 until i).sumOf{l[i][it]*v[it]})/l[i][i]
                return v
            }
            val y=solve(values.toDoubleArray())
            val next=grid.filter{it !in samples}.maxBy{p->
                val k=solve(Point(n){kernel(p,samples[it])})
                val mean=k.indices.sumOf{k[it]*y[it]}
                val sd=sqrt(max(0.0,1-k.sumOf{it*it}))
                mean+sd*.85
            }
            samples+=next
            values+=((probe(next)-initial)/3).coerceIn(-3.0,3.0)
        }
    }

    // Diagonal CMA-ES. Two generations of four, rank-mu plus the covariance
    // path, cumulative step-size adaptation and a reproducible random seed.
    private fun evolution(@Suppress("UNUSED_PARAMETER") initial:Double,probe:(Point)->Double){
        val random=Random(170)
        val mean=Point(3);val variance=Point(3){1.0}
        val pc=Point(3);val ps=Point(3)
        val weights=doubleArrayOf(.73,.27)
        val mu=1/weights.sumOf{it*it}
        var sigma=.64
        repeat(BUDGET/4){
            val generation=List(4){
                val x=Point(3){i->(mean[i]+sigma*sqrt(variance[i])*random.nextGaussian()).coerceIn(-1.0,1.0)}
                x to probe(x)
            }.sortedByDescending{it.second}
            for(j in mean.indices){
                val step=Point(2){i->(generation[i].first[j]-mean[j])/sigma}
                val delta=weights.indices.sumOf{step[it]*weights[it]}
                mean[j]+=sigma*delta
                ps[j]=.6*ps[j]+sqrt(.4*1.6*mu)*delta/sqrt(variance[j])
                pc[j]=.5*pc[j]+sqrt(.5*1.5*mu)*delta
                variance[j]=.78*variance[j]+.15*pc[j]*pc[j]+.07*weights.indices.sumOf{step[it].pow(2)*weights[it]}
            }
            sigma*=exp(.28*(sqrt(ps.sumOf{it*it})/1.596-1))
        }
    }
}
