package cn.lumina.player

import android.content.Context
import android.content.SharedPreferences
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.TextView

// Global, like the smart options. Selecting a colour must not reset a
// slider, override a role plan or turn whitening on when its value is zero.
internal class WhiteningPanel(ctx:Context,planned:Boolean=false):LinearLayout(ctx){
    private val prefs=ctx.smartPrefs()
    private val buttons=mutableMapOf<Whitening,TextView>()
    private val changed=SharedPreferences.OnSharedPreferenceChangeListener{_,_->refresh()}

    init{
        orientation=VERTICAL
        val line=put(ctx.row(),F,48)
        for(tone in Whitening.entries){
            if(line.childCount>0)line.gap(5)
            val button=line.put(ctx.label(tone.title,14,paper,true),0,42,1f)
            button.setOnClickListener{
                prefs.edit().putInt("v2",tone.select(ctx.enhancements())).apply()
            }
            buttons[tone]=button
        }
        val note=if(planned)"全局色调 · 美白强度随角色方案" else "美白色调 · 播放、角色、悬浮窗和导出共用"
        put(ctx.label(note,12,dim).apply{
            setAutoSizeTextTypeUniformWithConfiguration(9,12,1,TypedValue.COMPLEX_UNIT_SP)
        },F,34)
    }
    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        prefs.registerOnSharedPreferenceChangeListener(changed)
        refresh()
    }
    override fun onDetachedFromWindow(){
        prefs.unregisterOnSharedPreferenceChangeListener(changed)
        super.onDetachedFromWindow()
    }
    private fun refresh(){
        val active=Whitening.from(context.enhancements())
        for((tone,button) in buttons){
            val on=tone==active
            button.isSelected=on
            button.setTextColor(if(on)ink else paper)
            button.background=context.shape(if(on)accent else tile,14)
            button.contentDescription=tone.title+"美白"+if(on)"，已选中" else ""
        }
    }
}
