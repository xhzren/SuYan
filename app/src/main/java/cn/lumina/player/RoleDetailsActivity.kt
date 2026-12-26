package cn.lumina.player

import android.app.Activity
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.view.*
import android.widget.*
import java.util.Locale
import kotlin.math.roundToInt

class RoleDetailsActivity:Activity(){
    private lateinit var root:FrameLayout
    private var index=0
    private val changed:()->Unit={render()}

    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        index=state?.getInt("index")?:0
        root=FrameLayout(this).apply{setBackgroundColor(ink)}
        setContentView(root)
        if(Build.VERSION.SDK_INT>=30){
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener{v,insets->
                val a=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(a.left,a.top,a.right,a.bottom)
                insets
            }
            root.requestApplyInsets()
        }
        RoleStore.watch(this,changed)
        render()
    }
    override fun onSaveInstanceState(out:Bundle){
        out.putInt("index",index)
        super.onSaveInstanceState(out)
    }
    override fun onDestroy(){
        RoleStore.unwatch(changed)
        super.onDestroy()
    }

    private fun render(){
        root.removeAllViews()
        val book=RoleStore.book
        if(book==null && !RoleStore.failed){
            root.addView(label("正在读取参考照…",15,dim),F,F)
            return
        }
        val role=book?.roles?.find{it.id==intent.getStringExtra("id")}?:return finish()
        index=index.coerceIn(role.photos.indices)
        val ref=role.photos[index]
        val info=ref.info
        val page=row(true)
        root.addView(page,FrameLayout.LayoutParams(minOf(dp(540),resources.displayMetrics.widthPixels),F,Gravity.CENTER))
        val bar=page.put(row(),F,58)
        bar.put(symbol("back","返回角色库").tap{finish()},48,48)
        bar.put(label(role.name,20,paper,true).apply{gravity=Gravity.CENTER_VERTICAL},0,48,1f)
        bar.put(label(if(role===book.current)"正在使用" else "角色详情",13,accent,true),92,38)
        val nav=page.put(row(),F,52)
        fun step(offset:Int,title:String){
            val next=index+offset
            val enabled=next in role.photos.indices
            nav.put(label(title,14,if(enabled)accent else dim,true).apply{
                if(enabled)tap(plum,18){index=next;render()} else alpha=.45f
            },78,38)
        }
        nav.gap(16)
        step(-1,"上一张")
        nav.put(label("参考照  ${index+1} / ${role.photos.size}",14,paper,true),0,46,1f)
        step(1,"下一张")
        nav.gap(16)

        val body=row(true).apply{setPadding(dp(16),dp(10),dp(16),dp(24))}
        page.put(ScrollView(this).apply{addView(body,F,W)},F,0,1f)
        val photo=FrameLayout(this).apply{background=shape(tile,20);clipToOutline=true}
        val legacy=info==null
        body.put(photo,F,if(legacy)156 else (resources.configuration.screenHeightDp*0.43f).toInt().coerceIn(200,440))
        val image=ImageView(this).apply{
            scaleType=if(legacy)ImageView.ScaleType.CENTER_INSIDE else ImageView.ScaleType.FIT_CENTER
            contentDescription="第 ${index+1} 张参考照"
        }
        photo.addView(image,F,F)
        val hint=label("正在读取…",13,dim)
        photo.addView(hint,FrameLayout.LayoutParams(F,dp(32),Gravity.BOTTOM))
        if(info!=null){
            RoleStore.preview(info){bitmap->
                if(!isDestroyed && !isFinishing && page.parent===root){
                    if(bitmap==null)hint.text="预览图不可用，参考数据仍保留"
                    else{image.setImageBitmap(bitmap);hint.visibility=View.GONE}
                }
            }
        }else if(index==0){
            image.setImageBitmap(BitmapFactory.decodeByteArray(role.cover,0,role.cover.size))
            hint.text="旧版仅保存了首张照片的裁剪头像"
        }else hint.text="旧版未保存这张参考图"

        if(legacy)body.put(label("在角色库点「••• → 补充参考照或补回旧图」，重新选择当时的同一张照片。",13,accent).apply{
            setSingleLine(false);gravity=Gravity.START;setPadding(0,dp(10),0,0)
        },F)
        body.gap(16)
        val data=body.put(row(true),F)
        data.background=shape(tile,18)
        data.setPadding(dp(16),dp(8),dp(16),dp(8))
        fun stat(title:String,value:String){
            val line=data.put(row(),F,38)
            line.put(label(title,14,dim));line.gap()
            line.put(label(value,14,paper,true))
        }
        stat("姿态分类",if(ref.view==ViewKind.UNKNOWN)"旧版未记录" else ref.view.title)
        stat("与首张的余弦相似度",if(index==0)"首张基准" else
            String.format(Locale.ROOT,"%.3f",cosine(ref.vector,role.photos.first().vector)))
        if(info!=null){
            stat("分析图尺寸","${info.width} × ${info.height} px")
            stat("两眼外眼角间距","${info.eyeSpan.roundToInt()} px")
            stat("画面内轮廓点","${contour.size-info.missed} / ${contour.size}")
        }
        stat("人脸特征","${ref.vector.size} 维")
        stat("三维关键点","${ref.xyz.size/3} 个")
        body.gap(14)
        body.put(label("相似度用于比较同一角色的参考照，不代表识别成功率。像素值按导入时的分析图计算。",13,dim).apply{
            setSingleLine(false);gravity=Gravity.START;setLineSpacing(dp(4).toFloat(),1f)
        },F)
    }
}
