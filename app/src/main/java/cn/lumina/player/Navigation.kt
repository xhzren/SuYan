package cn.lumina.player

import android.content.Context
import android.view.*
import android.widget.*

internal enum class AppPage(val title:String,val icon:String,val parent:AppPage?=null){
    PLAY("播放","play"), OVERLAY("悬浮美颜","overlay"), ROLES("角色库","role"), SETTINGS("设置","settings"),
    NETWORK("播放网络视频","link",PLAY),
    BUFFER("播放缓冲","time",SETTINGS), CAPTURE("截图与延迟","overlay",SETTINGS),
    DEBUG("调试显示","expand",SETTINGS), ABOUT("关于映柔","info",SETTINGS),
    LICENSES("开源与模型许可","folder",ABOUT);

    val back get()=parent ?: PLAY.takeUnless{this==PLAY}
    companion object {
        val tabs=entries.filter{it.parent==null}
        const val ROLE_TAB="role_tab"
        const val RESULT_PAGE="result_page"
    }
}

// The role library keeps its own protected window. Both activities use
// the same tab bar, with exactly one active content page above it.
internal fun FrameLayout.pageShell(page:AppPage,wide:Boolean=false,select:(AppPage)->Unit):LinearLayout{
    val ctx=context
    val column=ctx.row(true)
    addView(column,F,F)
    val body=column.put(object:LinearLayout(ctx){
        val limit=ctx.dp(if(wide)820 else 560)
        init{orientation=VERTICAL;gravity=Gravity.CENTER_HORIZONTAL}
        override fun onMeasure(w:Int,h:Int){
            super.onMeasure(MeasureSpec.makeMeasureSpec(minOf(MeasureSpec.getSize(w),limit),MeasureSpec.EXACTLY),h)
        }
    },F,0,1f)
    if(page.parent==null){
        val compact=resources.configuration.screenHeightDp<480
        column.put(View(ctx).apply{setBackgroundColor(0x1affffff)},F,1)
        val nav=column.put(ctx.row(),F,if(compact)54 else 72)
        nav.setBackgroundColor(0xff17151f.toInt())
        for(tab in AppPage.tabs){
            val active=tab==page
            val color=if(active)accent else dim
            val entry=nav.put(ctx.row(!compact),0,F,1f)
            entry.tap{if(!active)select(tab)}
            entry.contentDescription=tab.title
            entry.isSelected=active
            entry.isFocusable=true
            val icon=entry.put(ctx.symbol(tab.icon,tab.title,if(active)ink else color,20),if(compact)38 else 54,30)
            if(active)icon.background=ctx.shape(accent,16)
            entry.gap(if(compact)5 else 3)
            entry.put(ctx.label(tab.title,12,color,active),W,18)
        }
    }else{
        val bar=body.put(ctx.row(),F,58)
        bar.put(ctx.symbol("back","返回").tap{select(page.parent)},52,48)
        bar.put(ctx.label(page.title,19,paper,true).apply{gravity=Gravity.CENTER_VERTICAL},0,46,1f)
        bar.gap(16)
    }
    return body
}

internal fun LinearLayout.pageTitle(title:String):LinearLayout{
    val bar=put(context.row(),F,66)
    bar.gap(20)
    bar.put(context.label(title,24,paper,true).apply{gravity=Gravity.CENTER_VERTICAL},0,52,1f)
    return bar
}

internal fun LinearLayout.pageList():LinearLayout{
    val scroll=put(ScrollView(context).apply{isVerticalScrollBarEnabled=false},F,0,1f)
    val content=context.row(true).apply{
        setPadding(context.dp(18),context.dp(4),context.dp(18),context.dp(24))
    }
    scroll.addView(content,F,W)
    return content
}

internal fun LinearLayout.noteLine(text:String,sz:Int=13,color:Int=dim){
    put(context.label(text,sz,color).apply{
        setSingleLine(false);gravity=Gravity.START
        setLineSpacing(context.dp(5).toFloat(),1f)
    },F,W)
}
internal fun LinearLayout.groupTitle(title:String){
    put(context.label(title,13,accent,true).apply{gravity=Gravity.CENTER_VERTICAL},F,36)
}
internal fun LinearLayout.option(icon:String,title:String,detail:String="",primary:Boolean=false,action:()->Unit){
    val ctx=context
    val line=put(ctx.row().tap(if(primary)plum else tile,18,if(primary)0x44c3a7ff else 0,action),F,W)
    line.setPadding(ctx.dp(15),ctx.dp(14),ctx.dp(12),ctx.dp(14))
    line.put(ctx.symbol(icon,title,if(primary)ink else accent,20).apply{
        background=ctx.shape(if(primary)accent else 0x13c3a7ff,13)
    },38,38)
    line.gap(13)
    val labels=line.put(ctx.row(true),0,W,1f)
    labels.put(ctx.label(title,16,paper,true).apply{gravity=Gravity.START;setSingleLine(false)},F,W)
    if(detail.isNotEmpty()){
        labels.gap(5)
        labels.noteLine(detail,12)
    }
    line.gap(8)
    line.put(ctx.symbol("next","进入",dim,16),20,36)
    gap(10)
}

internal fun LinearLayout.settingsPage(go:(AppPage)->Unit){
    pageTitle(AppPage.SETTINGS.title)
    val items=pageList()
    fun item(page:AppPage,hint:String)=items.option(page.icon,page.title,hint){go(page)}
    val seconds=context.localBufferSeconds()
    val debug=context.debugOptions()
    items.groupTitle("播放与显示")
    item(AppPage.BUFFER,if(seconds==0)"实时播放" else "本地视频预渲染 "+seconds+" 秒")
    item(AppPage.CAPTURE,"设置截图权限和各模式的预览延迟")
    item(AppPage.DEBUG,if(debug.active)"已开启 "+Integer.bitCount(debug.bits)+" 项" else "已关闭")
    items.gap(12)
    items.groupTitle("扩展")
    items.option("folder","插件中心","管理内置插件与独立设置"){ PluginCenterActivity.open(context) }
    items.gap(12)
    items.groupTitle("应用信息")
    item(AppPage.ABOUT,"版本 "+BuildConfig.VERSION_NAME+"  ·  使用说明与开源许可")
}
