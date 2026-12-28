package cn.lumina.player

import java.util.Locale
import kotlin.math.*

internal fun PlanResult.report():String=buildString{
    val before=initial.score
    val photos=before.readings.filterNot{it.video}
    val frames=before.readings.size-photos.size
    val answer=best
    fun number(n:Double)=String.format(Locale.ROOT,"%.1f",n)
    fun percent(n:Double?)=if(n==null)"未测" else number(n*100)+"%"
    fun mb(n:Long)=number(n/1048576.0)+" MB"
    fun seconds(ms:Long)=number(ms/1000.0)+" 秒"
    fun metric(title:String,get:(TrialScore)->Double?){
        append(title+"  "+percent(get(before)))
        if(answer!=null)append(" → "+percent(get(answer.score)))
        appendLine()
    }
    appendLine("${photos.size} 张照片 · "+photos.map{it.view.title}.distinct().joinToString("、"))
    appendLine(if(frames>1)"已核对短片中的 $frames 个相邻帧" else "仅评估照片，未验证动态稳定性")
    appendLine(if(cached)"已复用相同样本的 AI 皮肤分割和试调结果" else "全部样本已完成 AI 皮肤分割")
    if(before.readings.any{it.delicate})appendLine("部分画面纹理较少或较亮，已加强保护。")
    appendLine()
    if(matched){
        appendLine("当前已是推荐参数，无需重复调整。")
    }else if(answer==null){
        appendLine(if(before.safe)"未找到更合适的参数，建议保留当前方案。"
            else "效果变化较大，未找到通过保护检查的新参数。建议手动减弱后复查。")
    }else{
        val old=initial.plan;val next=answer.plan
        val changes=old.levels.indices.filter{old.levels[it]!=next.levels[it]}
        appendLine("建议调整 "+changes.size+" 项，预览不会自动保存。")
        for(i in changes.sortedByDescending{abs(old.levels[it]-next.levels[it])}.take(4)){
            appendLine(old.look.label(BeautyPlan.keys[i])+"  "+old.levels[i]+" → "+next.levels[i])
        }
    }
    appendLine()
    metric("最低特征相似度"){it.identity}
    metric("最大纹理损失"){max(0.0,it.loss)}
    metric("新增高亮占比"){it.clipping}
    if(frames>1){
        metric("轮廓跳变 / 眼距"){it.jump}
        metric("帧间提亮变化"){it.flicker}
    }
    if(cached)appendLine("以下为上次计算记录")
    appendLine("\n共试调 ${runs.sumOf{it.renders}} 组 · ${seconds(ms)}")
    for(run in runs)appendLine("${run.name}  ${run.renders} 组 · ${seconds(run.ms)} · ${mb(run.peakBytes)}")
    append("内存为进程堆采样峰值。相似度为特征向量余弦值，指标仅供对比。")
}
