package cn.lumina.player

import android.app.Activity
import android.app.AlertDialog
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
        val total=role.photos.size+role.targets.size
        index=index.coerceIn(0 until total)
        val ref=role.photos.getOrNull(index)
        val targetIndex=index-role.photos.size
        val target=role.targets.getOrNull(targetIndex)
        val info=ref?.info?:target?.info
        val page=row(true)
        root.addView(page,FrameLayout.LayoutParams(minOf(dp(540),resources.displayMetrics.widthPixels),F,Gravity.CENTER))
        val bar=page.put(row(),F,58)
        bar.put(symbol("back","返回角色库").tap{finish()},48,48)
        bar.put(label(role.name,20,paper,true).apply{gravity=Gravity.CENTER_VERTICAL},0,48,1f)
        bar.put(label("专属调节",13,accent,true).tap(plum,18){tune(book,role)},88,38)
        bar.gap(12)
        val nav=page.put(row(),F,52)
        fun step(offset:Int,title:String){
            val next=index+offset
            val enabled=next in 0 until total
            nav.put(label(title,14,if(enabled)accent else dim,true).apply{
                if(enabled)tap(plum,18){index=next;render()} else alpha=.45f
            },78,38)
        }
        nav.gap(16)
        step(-1,"上一张")
        val caption=if(ref!=null)"身份照 ${index+1} / ${role.photos.size}" else "目标照 ${targetIndex+1} / ${role.targets.size}"
        nav.put(label(caption,14,paper,true).apply{
            if(role.targets.isNotEmpty())tap{index=if(target!=null)0 else role.photos.size;render()}
        },0,46,1f)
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
        val view=ref?.view?:requireNotNull(target).view
        stat("姿态分类",if(view==ViewKind.UNKNOWN)"旧版未记录" else view.title)
        if(ref!=null)stat("与首张的余弦相似度",if(index==0)"首张基准" else
            String.format(Locale.ROOT,"%.3f",cosine(ref.vector,role.photos.first().vector)))
        if(info!=null){
            stat("分析图尺寸","${info.width} × ${info.height} px")
            stat("两眼外眼角间距","${info.eyeSpan.roundToInt()} px")
            stat("画面内轮廓点","${contour.size-info.missed} / ${contour.size}")
        }
        if(ref!=null){
            stat("人脸特征","${ref.vector.size} 维")
            stat("三维关键点","${ref.xyz.size/3} 个")
        }
        if(target!=null){
            fun value(x:Float)=String.format(Locale.ROOT,"%.3f",x)
            stat("脸宽 / 脸长",value(target.shape.width))
            stat("眼宽 / 脸宽",value(target.shape.eyes))
            stat("肤色亮度",value(target.light))
            stat("局部纹理",value(target.texture))
            stat("红润度",value(target.warmth))
            stat("明暗跨度",value(target.contrast))
        }
        body.gap(14)
        val note=if(ref!=null)"首张身份照为匹配基准。相似度不代表识别成功率。"
            else "目标照仅用于估算美颜参数，亮度和纹理受光线、压缩影响。"
        body.put(label(note+if(role.targets.isEmpty())" 在角色库点「•••」可添加目标照。" else " 点上方照片编号切换身份照和目标照。",13,dim).apply{
            setSingleLine(false);gravity=Gravity.START;setLineSpacing(dp(4).toFloat(),1f)
        },F)
        if(index>0){
            body.gap(16)
            val at=index
            body.put(label("移除这张照片",14,accent,true).tap(plum,20){
                AlertDialog.Builder(this).setTitle("移除 $caption？")
                    .setMessage("该照片的预览与分析数据将从此角色中删除。")
                    .setPositiveButton("移除"){_,_->
                        val next=if(ref!=null)role.copy(photos=role.photos.filterIndexed{i,_->i!=at})
                            else role.copy(targets=role.targets.filterIndexed{i,_->i!=targetIndex})
                        save(book,next)
                    }.setNegativeButton("取消",null).show()
            },F,44)
        }
    }

    private fun save(book:Catalog,role:Role){
        RoleStore.update(book,book.save(role,false)){ok->
            if(!ok && !isDestroyed)Toast.makeText(this,"保存失败，请重新打开详情再试",Toast.LENGTH_SHORT).show()
        }
    }

    private fun tune(book:Catalog,role:Role){
        val panel=row(true).apply{setPadding(dp(20),dp(8),dp(20),dp(16));setBackgroundColor(ink)}
        val bars=mutableListOf<SeekBar>()
        fun group(text:String){
            panel.put(label(text,13,accent,true).apply{setSingleLine(false);gravity=Gravity.START},F)
            panel.gap(8)
        }
        fun slider(name:String,v:Int,min:Int){
            val line=panel.put(row(),F,46)
            line.put(label(name,13,paper),60,36)
            val value=label("",13,accent,true)
            fun show(x:Int){value.text=if(min<0 && x>0)"+$x" else x.toString()}
            show(v)
            val bar=SeekBar(this).apply{
                max=100;progress=v-min;contentDescription=name
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onProgressChanged(b:SeekBar,p:Int,user:Boolean)=show(p+min)
                    override fun onStartTrackingTouch(b:SeekBar){}
                    override fun onStopTrackingTouch(b:SeekBar){}
                })
            }
            bars.add(bar);line.put(bar,0,42,1f);line.put(value,36,36)
        }
        group("在当前风格上加减，仅对本角色生效。")
        RoleTuning.knobs.forEachIndexed{i,k->slider(k.label,role.tuning.offsets[i],-50)}
        panel.gap(10)
        group("目标照参考强度 · ${role.targets.size} 张。没有目标照时不生效，全部设为 0 可停用参考。")
        RoleTuning.labels.forEachIndexed{i,title->slider(title,role.tuning.guidance[i],0)}
        val dialog=AlertDialog.Builder(this).setTitle(role.name+" · 专属调节")
            .setView(ScrollView(this).apply{addView(panel,F,W)})
            .setNegativeButton("取消",null).setNeutralButton("恢复默认",null)
            .setPositiveButton("保存"){_,_->
                val tuning=RoleTuning(bars.take(6).map{it.progress-50},bars.drop(6).map{it.progress})
                save(book,role.copy(tuning=tuning))
            }.create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener{
            val defaults=RoleTuning()
            bars.forEachIndexed{i,b->b.progress=if(i<6)50 else defaults.guidance[i-6]}
        }
    }
}
