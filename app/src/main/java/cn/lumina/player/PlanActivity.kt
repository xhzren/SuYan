package cn.lumina.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.*
import android.widget.*
import java.util.concurrent.Executors

@Suppress("DEPRECATION")
class PlanActivity:Activity(){
    private val worker=Executors.newSingleThreadExecutor()
    private lateinit var root:FrameLayout
    private lateinit var role:Role
    private lateinit var analysis:PlanAnalysis
    private val drafts=mutableListOf<BeautyPlan>()
    private var index=0
    private var selected=0
    private val previous=mutableMapOf<Int,BeautyPlan>()
    private var tuning:java.util.concurrent.Future<*>?=null
    private var progressDialog:AlertDialog?=null
    private var pinned:BeautyPlan?=null
    private var split=false
    private val current get()=drafts[selected]
    private val alive get()=!isFinishing && !isDestroyed
    private var active=false
    private var saving=false
    private var generating=false
    private var sourceRequest=0
    private var clip=false
    private val sources=mutableMapOf<String,Uri>()
    private var viewer:PlanViewer?=null
    private lateinit var layout:LinearLayout
    private lateinit var left:LinearLayout
    private lateinit var panel:ScrollView
    private lateinit var fields:LinearLayout
    private lateinit var angle:TextView
    private lateinit var movie:TextView
    private lateinit var favorite:TextView
    private lateinit var saved:TextView
    private lateinit var apply:TextView
    private lateinit var comparison:TextView
    private val modes=mutableListOf<TextView>()
    private val changed:()->Unit={sync()}
    private val preferences by lazy { getSharedPreferences("plan_preview",MODE_PRIVATE) }
    private fun preferred()=PlanStyle.entries.find{it.name==preferences.getString("first",null)}

    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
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
        index=state?.getInt("index")?:intent.getIntExtra("index",0)
        root.addView(label("正在读取角色…",15,dim),F,F)
        RoleStore.watch(this,changed)
        sync()
    }
    private fun sync(){
        if(!alive)return
        val book=RoleStore.book
        if(book==null && !RoleStore.failed)return
        val next=book?.roles?.find{it.id==intent.getStringExtra("id")}?:return finish()
        if(!::role.isInitialized){
            role=next
            index=index.coerceIn(role.photos.indices)
            generate()
        }else if(next!==role){
            if(next.photos!==role.photos || next.targets!=role.targets || next.pairs!=role.pairs){
                toast("参考资料已变化，请重新打开方案")
                finish()
            }else{role=next;if(viewer!=null)refresh()}
        }
    }
    private fun toast(message:String){
        if(alive)Toast.makeText(this,message,Toast.LENGTH_SHORT).show()
    }
    private fun generate(){
        if(generating || saving)return
        generating=true
        val snapshot=role
        val progress=label("正在分析身份照…",15,accent,true).apply{setBackgroundColor(ink);isClickable=true}
        root.addView(progress,F,F)
        viewer?.stopClip();clip=false
        sourceRequest++
        worker.execute{
            val result=try{
                RoleImport.plans(applicationContext,snapshot){n->
                    runOnUiThread{progress.text="正在分析身份照  $n / ${snapshot.photos.size}"}
                }
            }catch(_:InterruptedException){return@execute}
            catch(_:Exception){PlanAnalysis.generate(snapshot.photos,List(snapshot.photos.size){null})}
            runOnUiThread{
                if(!alive)return@runOnUiThread
                generating=false
                root.removeView(progress)
                analysis=result
                val first=viewer==null
                val prior=drafts.getOrNull(selected)
                // The active draft takes precedence over another draft of
                // the same style when regenerating from a loaded favorite.
                val retained=drafts.take(result.plans.size).associateBy{it.style}.toMutableMap()
                if(prior!=null)retained[prior.style]=prior
                previous.clear();drafts.clear()
                drafts.addAll(result.plans.map{fresh->retained[fresh.style]?.regenerate(fresh)?:fresh})
                selected=0;pinned=null;split=false
                if(first)build()
                if(first)load(role.plans.initial(drafts,preferred()?.name))
                else choose(drafts.indexOfFirst{it.style==prior?.style}.coerceAtLeast(0))
                photo(index)
            }
        }
    }
    private fun build(){
        root.removeAllViews()
        val page=row(true)
        root.addView(page,F,F)
        val top=page.put(row(),F,52)
        top.put(symbol("back","返回角色详情").tap{finish()},46,48)
        top.put(label("智能美颜方案",18,paper,true).apply{gravity=Gravity.CENTER_VERTICAL},0,48,1f)
        saved=top.put(label("已存",13,accent,true).tap(plum,17){library()},88,36)
        top.gap(12)
        layout=page.put(row(true),F,0,1f)
        left=layout.put(row(true),F,0,1f)
        viewer=left.put(PlanViewer(this,role,::toast),F,0,1f).also{if(active)it.resume()}
        val media=left.put(row(),F,46)
        media.put(symbol("back","上一张身份照",accent,18).tap{photo(index-1)},40,42)
        angle=media.put(label("",13,paper,true).tap{angles()},0,40,1f)
        media.put(symbol("next","下一张身份照",accent,18).tap{photo(index+1)},40,42)
        movie=media.put(label("看短片",13,accent,true).tap(plum,16){toggleClip()},76,34)
        media.gap(10)
        val compare=left.put(row(),F,40)
        compare.gap(10)
        listOf("单看","原画对比","方案对比").forEachIndexed{i,name->
            val button=compare.put(label(name,13,paper,true),0,36,1f)
            modes+=button
            button.setOnClickListener{
                if(i==2)pin()
                else{split=i==1;pinned=null;refresh()}
            }
            compare.gap(10)
        }
        comparison=left.put(label("",12,dim),F,30)
        fields=row(true).apply{setPadding(dp(14),dp(6),dp(14),dp(16))}
        panel=layout.put(ScrollView(this).apply{addView(fields,F,W)},F,0,1f)
        arrange()
        val buttons=page.put(row(),F,60)
        buttons.gap(14)
        favorite=buttons.put(label("",14,accent,true).tap(plum){toggleFavorite()},0,44,1f)
        buttons.gap(10)
        apply=buttons.put(label("",15,ink,true).tap(accent){
            save(role.plans.use(current),true)
        },0,44,1.55f)
        buttons.gap(14)
    }
    private fun arrange(){
        val screen=resources.configuration
        val wide=screen.screenWidthDp>screen.screenHeightDp
        layout.orientation=if(wide)LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        fun size(weight:Float)=if(wide)LinearLayout.LayoutParams(0,F,weight)
            else LinearLayout.LayoutParams(F,0,weight)
        left.layoutParams=size(if(wide)1f else 1.55f)
        panel.layoutParams=size(1f)
    }
    override fun onConfigurationChanged(newConfig:Configuration){
        super.onConfigurationChanged(newConfig)
        if(viewer!=null)arrange()
    }
    private fun choices()=(drafts+listOfNotNull(role.plans.selected)+role.plans.favorites).distinct()
    private fun pin(){
        val plans=choices()
        AlertDialog.Builder(this).setTitle("固定左侧方案 · 右侧可继续切换")
            .setItems(plans.mapIndexed{i,p->"${i+1}  ${p.style.title}"+if(p==current)"  ·  正在预览" else ""}
                .toTypedArray()){_,i->
                pinned=plans[i];split=true
                if(pinned==current)choose((selected+1)%analysis.plans.size) else refresh()
            }.show()
    }
    private fun chooseDefault(){
        val options=listOf<PlanStyle?>(null)+PlanStyle.entries
        val names=options.map{it?.title?:"跟随默认顺序"}.toTypedArray()
        AlertDialog.Builder(this).setTitle("未选用方案时优先预览")
            .setSingleChoiceItems(names,options.indexOf(preferred())){dialog,i->
                preferences.edit().putString("first",options[i]?.name).apply()
                dialog.dismiss()
                toast("下次打开生效，已选方案保持不变")
            }.setNegativeButton("取消",null).show()
    }
    private fun locks(){
        val plan=current
        val names=BeautyPlan.keys.mapIndexed{k,key->plan.look.label(key)+"   "+plan.levels[k]}.toTypedArray()
        val checked=BooleanArray(names.size){plan.locked(it)}
        AlertDialog.Builder(this).setTitle("锁定参数 · "+plan.style.title)
            .setMultiChoiceItems(names,checked){_,i,on->checked[i]=on}
            .setPositiveButton("确定"){_,_->
                var mask=0
                checked.forEachIndexed{i,value->if(value)mask=mask or (1 shl i)}
                if(mask!=plan.locks){
                    drafts[selected]=plan.copy(locks=mask)
                    previous.remove(selected)
                    choose(selected)
                }
            }.setNegativeButton("取消",null).show()
    }
    private fun library(){
        val plans=role.plans
        val actions=mutableListOf<Pair<String,()->Unit>>()
        plans.selected?.let{p->
            val state=if(plans.enabled)"当前" else "上次选用"
            actions+=("$state · "+p.style.title) to {load(p)}
            if(plans.enabled)actions+="停用专属方案，跟随播放器风格" to {save(plans.pause(),false)}
        }
        plans.favorites.forEachIndexed{i,p->actions+=("收藏 ${i+1} · "+p.style.title) to {load(p)}}
        actions+=("优先预览 · "+(preferred()?.title?:"默认顺序")) to {chooseDefault()}
        actions+="重新生成六套方案" to {
            AlertDialog.Builder(this).setTitle("重新分析身份照？")
                .setMessage("保留六套草稿中的锁定值，同风格以当前草稿为准。已选方案和收藏保持不变。")
                .setNegativeButton("取消",null).setPositiveButton("重新生成"){_,_->generate()}.show()
            Unit
        }
        AlertDialog.Builder(this).setTitle(role.name+" · 已存方案")
            .setItems(actions.map{it.first}.toTypedArray()){_,i->actions[i].second()}.show()
    }
    private fun load(plan:BeautyPlan){
        if(plan !in drafts)drafts.add(plan)
        choose(drafts.indexOf(plan))
    }
    private fun toggleFavorite(){
        val plan=current
        val plans=role.plans
        when{
            plan in plans.favorites->AlertDialog.Builder(this).setTitle("取消收藏「${plan.style.title}」？")
                .setMessage("不影响正在使用的方案。").setNegativeButton("返回",null)
                .setPositiveButton("取消收藏"){_,_->save(plans.toggle(plan),false)}.show()
            plans.favorites.size>=RolePlans.LIMIT->toast("最多收藏 12 套，请先取消一项收藏")
            else->save(plans.toggle(plan),false)
        }
    }
    private fun save(plans:RolePlans,select:Boolean){
        if(saving || generating)return
        val book=RoleStore.book?:return
        if(book.roles.none{it===role})return
        saving=true
        val next=role.copy(plans=plans)
        RoleStore.update(book,book.save(next,select)){ok->
            saving=false
            if(!ok)toast("保存失败，请重试")
            else if(select){toast("已选用 ${next.name} · ${plans.active?.style?.title}");finish()}
            else toast("已保存")
        }
    }
    private fun cancelSearch(){
        tuning?.cancel(true)
        tuning=null
        progressDialog?.dismiss()
        progressDialog=null
    }
    private fun optimize(){
        if(tuning!=null || saving || generating || !active)return
        val snapshot=role
        val base=current
        if(base.levels.indices.all{base.locked(it)}){
            toast("所有参数均已锁定，请先解锁需要试调的参数")
            return
        }
        val at=index
        val slot=selected
        val source=role.photos[at].origin?.source
        val uri=source?.let{sources[it]?:intent.data}
        if(clip)photo(index)
        val dialog=AlertDialog.Builder(this).setTitle("自动调参 · "+base.style.title)
            .setMessage("准备在本机试调…")
            .setNegativeButton("取消"){_,_->cancelSearch()}
            .setOnCancelListener{cancelSearch()}.show()
        progressDialog=dialog
        dialog.setCanceledOnTouchOutside(false)
        tuning=worker.submit{
            var error="本机暂时无法完成试调，已保留当前参数"
            val result=try{
                PlanRender.optimize(applicationContext,snapshot,at,uri,base){message->
                    runOnUiThread{if(progressDialog===dialog)dialog.setMessage(message)}
                }
            }catch(_:InterruptedException){return@submit}
            catch(e:PhotoProblem){error=e.message?:error;null}
            catch(_:Exception){null}
            catch(_:OutOfMemoryError){error="内存不足，已保留当前参数";null}
            runOnUiThread{
                if(progressDialog!==dialog)return@runOnUiThread
                dialog.dismiss();progressDialog=null;tuning=null
                if(!alive || !active || selected!=slot || current!=base)return@runOnUiThread
                if(result==null){toast(error);return@runOnUiThread}
                val report=AlertDialog.Builder(this).setTitle(base.style.title+" · 试调结果")
                    .setMessage(result.report()).setNegativeButton("保留当前",null)
                result.best?.let{change->
                    report.setPositiveButton("对比建议"){_,_->
                        previous[slot]=base
                        drafts[slot]=change.plan
                        pinned=base;split=true
                        choose(slot)
                    }
                }
                report.show()
            }
        }
    }

    private fun choose(i:Int){
        selected=i
        fields.removeAllViews()
        repeat(2){r->
            val line=fields.put(row(),F,46)
            repeat(3){col->
                if(col>0)line.gap(7)
                val j=3*r+col
                val on=j==i
                line.put(label(drafts[j].style.title,13,if(on)ink else paper,true)
                    .tap(if(on)accent else tile,14){choose(j)},0,40,1f)
            }
        }
        val actions=fields.put(row(),F,48)
        actions.put(label("自动调参",14,accent,true).tap(plum,14){optimize()},0,40,1f)
        actions.gap(8)
        val lockTitle=if(current.locks==0)"锁定参数" else "已锁 "+current.locks.countOneBits()+" 项"
        actions.put(label(lockTitle,13,paper).tap(tile,14){locks()},0,40,1f)
        previous[i]?.let{old->
            actions.gap(8)
            actions.put(label("撤销试调",13,paper).tap(tile,14){
                drafts[i]=old;previous.remove(i)
                if(pinned==old){pinned=null;split=false}
                choose(i)
            },0,40,1f)
        }
        val summary=fields.put(row(),F,44)
        summary.put(label(current.style.title+" · "+current.style.hint,12,accent,true).apply{
            gravity=Gravity.CENTER_VERTICAL;setSingleLine(false)
        },0,44,1f)
        summary.put(label("重置",13,dim).tap{
            if(pinned!=null && pinned==previous[i]){pinned=null;split=false}
            previous.remove(i)
            drafts[i]=current.regenerate(analysis.plans.first{it.style==current.style})
            choose(i)
        },52,40)
        fun note(s:String){
            fields.put(label(s,12,dim).apply{
                setSingleLine(false);gravity=Gravity.START;setLineSpacing(dp(3).toFloat(),1f)
            },F)
        }
        note("${role.photos.size} 张身份照 · ${analysis.angles} 个角度 · ${analysis.skinCount} 张肤质样本"+
            (if(analysis.shapeConfidence<.55f)"\n角度或清晰度有限，已降低脸型调整。" else "")+
            (if(analysis.skinCount==0)"\n肤质采样不足，使用基础肤质参数。" else ""))
        fields.gap(10)
        note("预览强度为 100，已计入目标照和配对学习的影响。选用后替代该角色的基础风格，播放时仍可调总强度。")
        if(current.locks!=0)note("标有「锁」的参数仅可手动修改。收藏或选用时一并保存锁定状态。")
        for((k,key) in BeautyPlan.keys.withIndex()){
            val line=fields.put(row(),F,48)
            val title=current.look.label(key)
            line.put(if(current.locked(k))label("锁 "+title,12,accent,true) else label(title,13,paper),78,40)
            val value=label(current.levels[k].toString(),13,accent,true)
            val slider=StrengthBar(this).apply{
                max=BeautyPlan.limits[k];progress=current.levels[k]
                contentDescription=if(current.locked(k))title+"，已锁定自动调整" else title
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onStartTrackingTouch(bar:SeekBar){}
                    override fun onStopTrackingTouch(bar:SeekBar){}
                    override fun onProgressChanged(bar:SeekBar,n:Int,user:Boolean){
                        if(!user || selected!=i)return
                        drafts[i]=current.edit(k,n)
                        value.text=n.toString()
                        refresh()
                    }
                })
            }
            line.put(slider,0,44,1f)
            line.put(value,34,40)
        }
        panel.scrollTo(0,0)
        refresh()
    }
    private fun refresh(){
        val mode=if(pinned!=null)2 else if(split)1 else 0
        modes.forEachIndexed{i,b->
            b.setTextColor(if(i==mode)accent else dim)
            b.background=shape(if(i==mode)plum else ink,15)
            b.isSelected=i==mode
        }
        comparison.text=if(pinned!=null && pinned==previous[selected])
            "左 · 调参前      右 · 当前草稿"
            else if(split)"左 · ${pinned?.style?.title?:"原画"}      右 · ${current.style.title}"
            else "预览 · ${current.style.title}"
        saved.text="已存方案  ⋯"
        favorite.text=if(current in role.plans.favorites)"★ 已收藏" else "☆ 收藏"
        apply.text=if(current==role.plans.active && role.id==RoleStore.book?.selected)"已选用 · 完成" else "保存并选用"
        viewer?.compare(current,pinned,split)
    }
    private fun angles(){
        AlertDialog.Builder(this).setTitle("预览角度")
            .setItems(role.photos.mapIndexed{i,p->"${i+1}  "+p.view.title+
                (p.origin?.let{"  ·  "+ClipTime.text(it.ptsUs/1000,true)}?:"")}.toTypedArray()){_,i->photo(i)}.show()
    }
    private fun photo(at:Int){
        val request=++sourceRequest
        index=(at+role.photos.size)%role.photos.size
        val ref=role.photos[index]
        clip=false
        viewer?.stopClip()
        movie.visibility=if(ref.origin!=null)View.VISIBLE else View.GONE
        movie.text="看短片"
        movie.isEnabled=false
        angle.text="${ref.view.title}  ${index+1} / ${role.photos.size}  ▾"
        val info=ref.info
        if(info==null){
            viewer?.photo(if(index==0)BitmapFactory.decodeByteArray(role.cover,0,role.cover.size) else null)
            return
        }
        RoleStore.preview(info){image->
            if(alive && request==sourceRequest){
                movie.isEnabled=true
                viewer?.photo(image)
            }else image?.recycle()
        }
    }
    private fun toggleClip(){
        if(clip){photo(index);return}
        val source=role.photos[index].origin?.source?:return
        val uri=sources[source]?:intent.data
        if(uri==null)pickVideo() else openClip(uri,true)
    }
    private fun pickVideo(){
        try{
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
                type="video/*";addCategory(Intent.CATEGORY_OPENABLE);addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },42)
        }catch(_:android.content.ActivityNotFoundException){toast("请启用系统文件选择器")}
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==42 && resultCode==RESULT_OK && ::role.isInitialized && viewer!=null)
            data?.data?.let{openClip(it,false)}
    }
    private fun openClip(uri:Uri,automatic:Boolean){
        val origin=role.photos[index].origin?:return
        val request=++sourceRequest
        movie.isEnabled=false;movie.text="核对中"
        worker.execute{
            val video=runCatching{PlanClip.open(applicationContext,uri,origin)}.getOrNull()
            runOnUiThread{
                if(!alive || request!=sourceRequest)return@runOnUiThread
                movie.isEnabled=true;movie.text="看短片"
                if(video==null){
                    sources.remove(origin.source)
                    if(automatic && active)pickVideo() else toast("无法核对原视频，请选择选片时的视频")
                }else if(active){
                    sources[origin.source]=uri
                    clip=true;movie.text="回照片"
                    viewer?.play(video){
                        clip=false;movie.text="看短片";toast("短片解码失败，已返回照片")
                    }
                }
            }
        }
    }
    override fun onSaveInstanceState(out:Bundle){
        out.putInt("index",index)
        super.onSaveInstanceState(out)
    }
    override fun onResume(){super.onResume();active=true;viewer?.resume()}
    override fun onPause(){active=false;cancelSearch();viewer?.pause();super.onPause()}
    override fun onDestroy(){
        RoleStore.unwatch(changed)
        worker.shutdownNow();viewer?.close()
        super.onDestroy()
    }
}
