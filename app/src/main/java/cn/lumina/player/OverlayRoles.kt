package cn.lumina.player

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.*
import android.view.WindowManager.LayoutParams as Params
import android.widget.*

/** A bounded window. Never leave the shared task to select a role. */
internal class OverlayRoles(private val ctx:Context,private val protection:Int) {
    private val wm=ctx.getSystemService(WindowManager::class.java)
    private var panel:LinearLayout?=null
    private var saving=false
    private val changed:()->Unit={panel?.let{render(it)}}

    fun dismiss(){
        val host=panel?:return
        panel=null
        RoleStore.unwatch(changed)
        wm.removeViewImmediate(host)
    }

    fun toggle(area:Box){
        if(panel!=null){dismiss();return}
        val host=ctx.row(true).apply{
            background=ctx.shape(ink,18,plum)
            setPadding(ctx.dp(8),0,ctx.dp(8),ctx.dp(6))
        }
        val w=minOf(ctx.dp(312),area.w)
        val h=minOf(ctx.dp(110+minOf(6,RoleStore.book?.roles?.size?.coerceAtLeast(1)?:1)*50),area.h)
        val flags=protection or Params.FLAG_NOT_FOCUSABLE or Params.FLAG_LAYOUT_IN_SCREEN
        val spec=Params(w,h,Params.TYPE_APPLICATION_OVERLAY,flags,PixelFormat.TRANSLUCENT).apply{
            gravity=Gravity.TOP or Gravity.LEFT
            x=area.x+(area.w-w)/2;y=area.y+(area.h-h)/2
            if(Build.VERSION.SDK_INT>=30)setFitInsetsTypes(0)
        }
        wm.addView(host,spec)
        panel=host
        RoleStore.watch(ctx,changed)
        render(host)
    }

    private fun render(host:LinearLayout){
        host.removeAllViews()
        val book=RoleStore.book
        val bar=host.put(ctx.row(),F,46)
        bar.gap(8)
        bar.put(ctx.label(if(saving)"正在切换…" else "选择美颜角色",15,paper,true)
            .apply{gravity=Gravity.CENTER_VERTICAL},0,44,1f)
        bar.put(ctx.symbol("exit","收起角色选择",dim,19).tap{dismiss()},44,44)
        val list=ctx.row(true)
        host.put(ScrollView(ctx).apply{addView(list,F,W)},F,0,1f)
        if(book==null){
            list.put(ctx.label(if(RoleStore.failed)"角色库读取失败，已保留原画" else "正在读取角色库…",13,dim),F,48)
            return
        }
        fun choice(role:Role?){
            val current=role===book.current
            val title=role?.let{it.name+(it.plans.active?.let{p->" · "+p.style.title}?:"")}?:"不使用角色 · 全部人脸"
            val item=list.put(ctx.row(),F,50)
            item.gap(10)
            item.put(ctx.label(title,14,if(current)accent else paper,current)
                .apply{gravity=Gravity.CENTER_VERTICAL},0,48,1f)
            if(current)item.put(ctx.label("✓",16,accent,true),32,48)
            item.gap(6)
            item.tap(if(current)plum else 0,12){
                if(panel!==host || saving)return@tap
                if(current){dismiss();return@tap}
                saving=true
                render(host)
                RoleStore.update(book,book.copy(selected=role?.id)){ok->
                    saving=false
                    if(panel===host && ok)dismiss() else panel?.let{render(it)}
                    if(!ok && panel!=null)Toast.makeText(ctx,"切换失败，请重试",Toast.LENGTH_SHORT).show()
                }
            }
        }
        choice(null)
        for(role in book.roles)choice(role)
        if(book.roles.isEmpty())list.put(ctx.label("可在映柔「角色库」新建角色",13,dim),F,48)
    }
}
