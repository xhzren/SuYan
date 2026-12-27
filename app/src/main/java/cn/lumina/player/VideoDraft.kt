package cn.lumina.player

import cn.lumina.player.RoleImport.Choice

/** One picker session. Only finish() commits a round's final shortlist.
 * Progress can replace its provisional majority without touching older rounds. */
internal class VideoDraft(private val known:List<ReferenceFace>){
    private val collected=mutableListOf<Choice>()
    private val stamps=hashSetOf<Long>()
    private val hashes=hashSetOf<String>()
    private val checked=linkedSetOf<Choice>()
    private var edited=false
    val items:List<Choice> get()=collected
    val room=MAX_PHOTOS-known.size
    val selected:List<Choice> get()=checked.toList()
    val anchor:Choice? get()=if(known.isEmpty())checked.firstOrNull() else null
    var pending:List<Choice> = emptyList()
        private set

    // Each VideoPool already deduplicates within a round. Between rounds keep
    // alternative frames of the same view so the user can pick a favorite.
    fun preview(shortlist:List<Choice>){
        pending=shortlist.filter{choice->
            val frame=requireNotNull(choice.candidate.ref.origin)
            frame.ptsUs !in stamps && frame.digest !in hashes
        }
    }
    fun finish():Int{
        val before=collected.size
        for(item in pending){
            val frame=requireNotNull(item.candidate.ref.origin)
            if(frame.ptsUs in stamps || frame.digest in hashes)continue
            stamps+=frame.ptsUs
            hashes+=frame.digest
            collected+=item
            if(!edited && problemWith(item)==null)checked.add(item)
        }
        pending=emptyList()
        return collected.size-before
    }

    private fun matches(a:ReferenceFace,b:ReferenceFace)=cosine(a.vector,b.vector)>=.46f
    private fun problemWith(item:Choice):String?{
        if(checked.size>=room)return "本次最多可保存 $room 张，请先取消一张"
        val ref=item.candidate.ref
        val base=known.firstOrNull()?:anchor?.candidate?.ref
        if(base!=null && !matches(base,ref))return "与基准照不匹配，请先取消已选照片或换一张"
        if(checked.any{cosine(it.candidate.ref.vector,ref.vector)>.985f} ||
            known.any{cosine(it.vector,ref.vector)>.985f})return "与已选或已保存的照片过于相似"
        return null
    }
    fun isChecked(item:Choice)=item in checked
    fun toggle(item:Choice):String?{
        require(item in collected)
        if(!checked.remove(item)){
            problemWith(item)?.let{return it}
            checked.add(item)
        }
        edited=true
        return null
    }
    fun clearChecks(){checked.clear();edited=true}

    // Two oblique views can both match the old anchor without matching each
    // other. Revalidate after the user unchecks the original anchor.
    val conflict:Boolean get(){
        val base=anchor?.candidate?.ref?:return false
        return checked.any{!matches(base,it.candidate.ref)}
    }
    val canSave get()=checked.size in 1..room && !conflict
}
