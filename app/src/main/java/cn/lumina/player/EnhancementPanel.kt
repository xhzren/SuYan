package cn.lumina.player

import android.content.Context
import android.view.Gravity
import android.widget.*

internal fun Context.smartPrefs()=getSharedPreferences("smart-beauty",Context.MODE_PRIVATE)
internal fun Context.enhancements()=smartPrefs().run{
    getInt("v2",getInt("enabled",127) or Enhancement.SKIN.bit or Enhancement.CLEAN.bit)
}

// Shared by all surfaces, independent of each player's current style.
internal class EnhancementPanel(ctx:Context):LinearLayout(ctx){
    private val buttons=mutableMapOf<Enhancement,TextView>()
    private val changed=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,_->refresh()}
    init{
        orientation=VERTICAL
        for(group in Enhancement.entries.chunked(5)){
            val line=put(ctx.row(),F,46)
            for(item in group){
                if(line.childCount>0)line.gap(4)
                val button=line.put(ctx.label(item.title,13,paper,true),0,40,1f)
                button.setHorizontallyScrolling(false)
                button.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,android.util.TypedValue.COMPLEX_UNIT_SP)
                button.setOnClickListener{
                    val next=ctx.enhancements() xor item.bit
                    ctx.smartPrefs().edit().putInt("v2",next).apply()
                    if(item==Enhancement.UPSCALE && item.enabled(next))
                        Toast.makeText(ctx,"实验功能，仅放大显示时生效，可能增加耗电",Toast.LENGTH_SHORT).show()
                }
                buttons[item]=button
            }
        }
        refresh()
    }
    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        context.smartPrefs().registerOnSharedPreferenceChangeListener(changed)
        refresh()
    }
    override fun onDetachedFromWindow(){
        context.smartPrefs().unregisterOnSharedPreferenceChangeListener(changed)
        super.onDetachedFromWindow()
    }
    private fun refresh(){
        val flags=context.enhancements()
        for((item,b) in buttons){
            val on=item.enabled(flags)
            b.isSelected=on
            b.setTextColor(if(on)ink else dim)
            b.background=context.shape(if(on)accent else tile,12)
            b.contentDescription=item.title+if(on)"，已开启" else "，已关闭"
        }
    }
}
