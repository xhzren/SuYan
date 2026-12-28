package cn.lumina.player

// Stable even if the gallery order changes. Prefer distinct angles and
// fall back to the next verified reference when a preview is unavailable.
internal fun Role.trialOrder():List<ReferenceFace>{
    val ranked=photos.filter{it.info!=null}.sortedWith(
        compareByDescending<ReferenceFace>{it.origin?.quality?:.9f}
            .thenBy{it.info!!.missed}.thenByDescending{it.info!!.eyeSpan}.thenBy{it.info!!.id})
    val first=ranked.distinctBy{it.view}
    return first+(ranked-first.toSet())
}

// Retain only fingerprints, numeric readings and recipes, never image data,
// identity embeddings, URIs or a Role. The subject has no playback override.
internal data class TrialKey(val subject:String,val flags:Int,val current:BeautyPlan,val frames:String)

internal object TrialCache {
    private val results=LinkedHashMap<TrialKey,PlanResult>(32,.75f,true)
    @Synchronized fun find(key:TrialKey)=results[key]?.copy(cached=true)

    @Synchronized fun store(key:TrialKey,result:PlanResult){
        if(Thread.currentThread().isInterrupted)throw InterruptedException()
        fun put(recipe:BeautyPlan,report:PlanResult){
            results[key.copy(current=recipe)]=report
            if(results.size>24)results.remove(results.keys.first())
        }
        put(key.current,result)
        // Accepting the displayed recommendation changes the current values,
        // but the exact same measurements already cover this recipe.
        result.suggestion()?.let{put(it,result.asMatched())}
    }
}
