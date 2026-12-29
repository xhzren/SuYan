package cn.lumina.player

import android.app.*
import android.content.*
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.*
import android.text.InputFilter
import android.view.*
import android.widget.*
import java.util.concurrent.Executors
import kotlin.math.min

@Suppress("DEPRECATION")
class RoleActivity:Activity(){
    private lateinit var root:FrameLayout
    private val worker=Executors.newSingleThreadExecutor()
    private var waitingForStore:List<Uri>?=null
    private val changed:()->Unit={
        val pending=waitingForStore
        if(pending!=null){
            waitingForStore=null
            busy=false
            render()
            if(RoleStore.book!=null)importPhotos(pending)
        }else if(!busy)render()
    }
    private var picker:VideoPicker?=null
    // Use the temporary picker grant only while this gallery is alive.
    private var recentVideo:VideoSource?=null
    private var busy=false
    private var pendingId:String?=null
    private var pendingName=""
    private enum class Import { PHOTOS, TARGETS, VIDEO, BEFORE, AFTER }
    private var mode=Import.PHOTOS
    private var original:Uri?=null
    private var cancelImport:(()->Unit)?=null
    private val ready get()=!isDestroyed && !isFinishing

    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        window.addFlags(captureFlags())
        pendingId=state?.getString("id")
        mode=Import.entries.getOrNull(state?.getInt("mode")?:0)?:Import.PHOTOS
        original=state?.getString("original")?.let(Uri::parse)
        pendingName=state?.getString("name").orEmpty()
        root=FrameLayout(this).apply{setBackgroundColor(ink)}
        setContentView(root)
        root.setOnApplyWindowInsetsListener{view,insets->
            if(Build.VERSION.SDK_INT>=30){
                val a=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(a.left,a.top,a.right,a.bottom)
            }
            insets
        }
        if(Build.VERSION.SDK_INT>=30)window.setDecorFitsSystemWindows(false)
        root.requestApplyInsets()
        RoleStore.watch(this,changed)
        render()
    }
    override fun onSaveInstanceState(out:Bundle){
        super.onSaveInstanceState(out)
        out.putInt("mode",mode.ordinal)
        out.putString("original",original?.toString())
        out.putString("id",pendingId);out.putString("name",pendingName)
    }
    override fun onConfigurationChanged(newConfig:android.content.res.Configuration){
        super.onConfigurationChanged(newConfig)
        if(!busy)render()
    }
    override fun onBackPressed(){
        cancelImport?.invoke()?:super.onBackPressed()
    }
    override fun onStop(){
        picker?.background()
        super.onStop()
    }
    override fun onDestroy(){
        picker?.close()
        RoleStore.unwatch(changed);worker.shutdownNow();super.onDestroy()
    }
    private fun alert(title:String,message:String){
        if(ready)AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton("知道了",null).show()
    }
    private fun note(s:String)=label(s,13,dim).apply{
        setSingleLine(false);gravity=Gravity.START;setLineSpacing(dp(5).toFloat(),1f)
    }
    private fun render(){
        if(!ready)return
        root.removeAllViews()
        val book=RoleStore.book
        val selected=book?.current
        val tab=intent.getBooleanExtra(AppPage.ROLE_TAB,false)
        val page=if(tab)root.pageShell(AppPage.ROLES){destination->
            setResult(RESULT_OK,Intent().putExtra(AppPage.RESULT_PAGE,destination.name))
            finish()
            overridePendingTransition(0,0)
        }else row(true).also{
            root.addView(it,FrameLayout.LayoutParams(dp(min(540,resources.configuration.screenWidthDp)),F,Gravity.CENTER))
        }
        val bar=if(tab)page.pageTitle("角色库") else page.put(row(),F,62).apply{
            gap(6)
            put(symbol("back","返回").tap{finish()},48,48)
            put(label("角色库",21,paper,true).apply{gravity=Gravity.CENTER_VERTICAL},0,48,1f)
        }
        if(book!=null)bar.put(label("＋  新建",14,accent,true).tap(plum,18){editName(null)},90,38)
        bar.gap(18)
        val list=page.pageList()
        if(book==null){
            list.put(note(if(RoleStore.failed)"读取失败，已暂停角色美颜并保留原画。" else "正在打开角色库…"),F)
            if(RoleStore.failed){
                list.gap(18)
                list.put(label("重新读取",15,accent,true).tap(plum){RoleStore.load();render()},F,48)
                list.gap(12)
                list.put(label("清空损坏的角色库",14,dim).tap{
                    AlertDialog.Builder(this).setTitle("清空本机角色库？")
                        .setMessage("所有角色将永久删除，并恢复为全部人脸。")
                        .setPositiveButton("清空"){_,_->save(null,Catalog())}.setNegativeButton("取消",null).show()
                },F,48)
            }
            return
        }
        val card=list.put(row(true),F)
        card.background=shape(plum,22,0x30c3a7ff)
        card.setPadding(dp(18),dp(16),dp(18),dp(18))
        val line=card.put(row(),F,32)
        line.put(symbol("beauty","美颜范围",accent,19),22,26)
        line.gap(7)
        line.put(label("美颜范围",13,accent,true));line.gap()
        if(selected!=null)line.put(label("恢复全部",13,pop,true).tap{save(book,book.copy(selected=null))},76,32)
        card.put(label(selected?.let{"仅  "+it.name+(it.plans.active?.let{p->" · "+p.style.title}?:"")}?:"全部人脸",23,paper,true)
            .apply{gravity=Gravity.CENTER_VERTICAL},F,42)
        card.gap(4)
        card.put(note(if(selected!=null)"未匹配时显示原画。匹配后，美白也可能提亮手、颈部和暖色背景，其他效果仅用于该角色。"
            else "选择角色后，仅在匹配时启用美颜。美白与普通模式使用相同的提亮方式。"),F)
        if(book.roles.isNotEmpty())card.gap(8)
        if(book.roles.isNotEmpty())card.put(note("点头像或「详情」生成智能美颜方案，普通身份照即可。点「•••」可补图或配对学习。"),F)
        list.gap(22)
        val title=list.put(row(),F,36)
        title.put(label("我的角色",16,paper,true));title.gap(8);title.put(label(book.roles.size.toString(),13,dim))
        title.gap();title.put(label("仅本机保存",12,dim))
        list.gap(8)
        if(book.roles.isEmpty()){
            val empty=list.put(row(true),F)
            empty.background=shape(tile,20)
            empty.setPadding(dp(20),dp(23),dp(20),dp(20))
            empty.put(symbol("role","创建角色",accent,42),60,58)
            empty.put(label("从照片或视频开始",18,paper,true),F,40)
            empty.put(note("选择清晰单人照片，或从单人转头视频中自动挑选多个角度。保存前可以检查视频候选。"),F)
            empty.gap(20)
            empty.put(label("创建第一个角色",15,ink,true).tap(accent,24){editName(null)},F,48)
        }
        for(role in book.roles){
            val on=role===selected
            val item=list.put(row(),F,84)
            item.background=shape(if(on)plum else tile,18,if(on)accent else 0)
            item.gap(12)
            val select=item.put(row(),0,72,1f)
            fun details(){
                startActivity(Intent(this,RoleDetailsActivity::class.java).putExtra("id",role.id).apply{
                    recentVideo?.let{video->if(role.photos.any{it.origin?.source==video.id})data=video.uri}
                })
            }
            select.put(ImageView(this).apply{
                contentDescription="查看"+role.name+"的参考照"
                setOnClickListener{details()}
                setImageBitmap(BitmapFactory.decodeByteArray(role.cover,0,role.cover.size))
                background=shape(ink,26);clipToOutline=true;scaleType=ImageView.ScaleType.CENTER_CROP
            },52,52)
            select.gap(12)
            val text=select.put(row(true),0,60,1f)
            text.put(label(role.name,16,paper,true).apply{gravity=Gravity.CENTER_VERTICAL},F,30)
            val kinds=role.photos.map{it.view}.distinct().filter{it!=ViewKind.UNKNOWN}
            val views=kinds.joinToString(" · "){it.title}
            text.put(label("${role.photos.size} 身份 · ${role.targets.size} 目标 · ${role.pairs.size} 配对  $views",12,dim).apply{
                gravity=Gravity.CENTER_VERTICAL;ellipsize=android.text.TextUtils.TruncateAt.END
            },F,22)
            select.put(label(if(on)"✓ 已选" else "选用",13,if(on)accent else paper,true),60,40)
            select.tap{if(!on)save(book,book.copy(selected=role.id))}
            item.put(label("详情",13,accent,true).tap{details()},44,48)
            item.put(label("•••",16,dim,true).apply{contentDescription="管理"+role.name}.tap{manage(role)},44,48)
            list.gap(10)
        }
        list.gap(16)
        list.put(note("请只使用本人或已获授权的照片和视频。身份照、目标照和配对缩略图、肤质和光影统计、已存方案、人脸特征、角度、检测数据、三维轮廓和头像加密保存在此设备，不保存原图。删除角色或卸载应用会移除这些数据。"),F)
        list.put(label("清除视频筛选记录",14,accent,true).tap{
            AlertDialog.Builder(this).setTitle("清除本机视频筛选记录？")
                .setMessage("移除所有临时人脸分析和上次选择的片段。已确认的角色和参考图将保留。")
                .setNegativeButton("取消",null).setPositiveButton("清除"){_,_->
                    worker.execute{
                        val ok=ScanHistory.clear(noBackupFilesDir)
                        runOnUiThread{if(ready)Toast.makeText(this,if(ok)"已清除" else "清除失败，请重试",Toast.LENGTH_SHORT).show()}
                    }
                }.show()
        },F,48)
    }
    private fun manage(role:Role){
        val counts=role.photos.groupingBy{it.view}.eachCount().entries
            .joinToString("、"){"${it.key.title} ${it.value}"}
        AlertDialog.Builder(this).setTitle("${role.name} · $counts")
            .setItems(arrayOf(if(role.photos.any{it.info==null})"补充参考照或补回旧图" else "补充参考照","从视频补充身份照","配对学习 · 原照和美颜照","添加美颜目标照","重命名","删除角色")){_,choice->
                when(choice){
                    0->pick(role,role.name)
                    1->pick(role,role.name,Import.VIDEO)
                    2->{
                        if(role.pairs.size>=MAX_PAIRS)return@setItems alert("配对已满","请先在详情中移除一组。")
                        AlertDialog.Builder(this).setTitle("配对学习 · 第一步")
                            .setMessage("先选一张原照，再选这张原照美颜后的版本。可分别添加正面、侧脸或低头等角度，最多 8 组。两张照片仅用于学习差异。")
                            .setNegativeButton("取消",null).setPositiveButton("选择原照"){_,_->pick(role,role.name,Import.BEFORE)}.show()
                    }
                    3->AlertDialog.Builder(this).setTitle("美颜目标照 · 可选")
                        .setMessage("选同一个人美颜后的清晰正面照，最多 3 张。仅估算脸型、五官、肤质和光影参数，不参与播放识别。")
                        .setNegativeButton("取消",null).setPositiveButton("选择照片"){_,_->pick(role,role.name,Import.TARGETS)}.show()
                    4->editName(role)
                    else->{
                        val book=RoleStore.book?:return@setItems
                        val hint=if(book.current===role)"\n删除后会恢复为全部人脸。" else ""
                        AlertDialog.Builder(this).setTitle("删除「${role.name}」？")
                            .setMessage("将移除此角色的头像、参考图和人脸数据。此操作无法撤销。"+hint)
                            .setPositiveButton("删除"){_,_->save(book,book.remove(role))}
                            .setNegativeButton("取消",null).show()
                    }
                }
            }.show()
    }
    private fun editName(role:Role?){
        val book=RoleStore.book?:return
        if(role==null && book.roles.size>=100){alert("角色库已满","最多保存 100 个角色。");return}
        val input=EditText(this).apply{
            setSingleLine();filters=arrayOf(InputFilter.LengthFilter(32))
            hint="角色名称";setText(role?.name?:"角色 ${book.roles.size+1}");selectAll()
        }
        val box=FrameLayout(this).apply{setPadding(dp(20),dp(8),dp(20),0);addView(input)}
        val dialog=AlertDialog.Builder(this).setTitle(if(role==null)"创建角色" else "重命名")
            .setView(box).setNegativeButton("取消",null)
            .setPositiveButton(if(role==null)"选择照片" else "保存",null)
        if(role==null)dialog.setMessage("可选 1–12 张单人照，或自动筛选单人视频。首张为身份基准，保存后自动选用。")
            .setNeutralButton("从视频筛选",null)
        val shown=dialog.show()
        fun submit(source:Import){
            val name=input.text.toString().trim()
            if(name.isEmpty() || book.roles.any{it!==role && it.name==name}){
                input.error="请输入不重复的角色名称";return
            }
            shown.dismiss()
            if(role==null)pick(null,name,source)
            else save(book,book.save(role.copy(name=name),false))
        }
        shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{submit(Import.PHOTOS)}
        if(role==null)shown.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener{submit(Import.VIDEO)}
    }
    private fun pick(role:Role?,name:String,source:Import=Import.PHOTOS){
        if(source==Import.TARGETS && role?.targets?.size==MAX_TARGETS)return alert("目标照已满","请先在详情中移除一张。")
        if(role!=null && role.photos.size==MAX_PHOTOS && (source==Import.VIDEO ||
            source==Import.PHOTOS && role.photos.all{it.info!=null})){
            alert("参考照已满","每个角色最多保存 12 张身份照。");return
        }
        original=null
        mode=source
        pendingName=name;pendingId=role?.id
        chooseFile()
    }
    private fun chooseFile(){
        try{
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
                type=if(mode==Import.VIDEO)"video/*" else "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE,mode==Import.PHOTOS || mode==Import.TARGETS)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },101)
        }catch(_:ActivityNotFoundException){alert("无法选择文件","请启用系统文件选择器。")}
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=101 || pendingName.isBlank())return
        if(resultCode!=RESULT_OK || data==null){original=null;return}
        val uris=linkedSetOf<Uri>()
        data.clipData?.let{clip->repeat(clip.itemCount){clip.getItemAt(it).uri?.let(uris::add)}}
        data.data?.let(uris::add)
        if(uris.isEmpty())return
        if(mode==Import.BEFORE){
            original=uris.first()
            AlertDialog.Builder(this).setTitle("配对学习 · 第二步")
                .setMessage("请选择刚才那张原照美颜后的版本，保留相同角度、表情和构图。")
                .setNegativeButton("取消"){_,_->original=null}
                .setPositiveButton("选择美颜照"){_,_->mode=Import.AFTER;chooseFile()}.show()
            return
        }
        importPhotos(uris.toList())
    }
    private fun importPhotos(uris:List<Uri>){
        val book=RoleStore.book
        if(book==null){
            if(!RoleStore.failed){waitingForStore=uris;loading("正在打开角色库…")}
            return
        }
        val old=book.roles.firstOrNull{it.id==pendingId}
        if(pendingId!=null && old==null)return
        if(mode==Import.VIDEO || mode==Import.AFTER){
            val before=original
            original=null
            if(mode==Import.AFTER && (before==null || old==null))return alert("请重新选择","未找到对应原照")
            analyze(book,old,uris.first(),before)
            return
        }
        val target=mode==Import.TARGETS
        val room=if(target)MAX_TARGETS-(old?.targets?.size?:0) else MAX_PHOTOS-(old?.photos?.count{it.info!=null}?:0)
        if(uris.size !in 1..room)return alert("请选择 1 至 ${room} 张照片","每个角色最多 12 张身份照和 3 张目标照。")
        val name=pendingName
        val status=loading("正在加载本机模型…")
        worker.execute {
            try{
                val (role,errors,images)=RoleImport.enroll(applicationContext,uris,old,name,target){i->
                    runOnUiThread{status.text="正在分析照片  $i / ${uris.size}"}
                }
                runOnUiThread{if(ready)save(book,book.save(role,old==null),errors,images)}
            }catch(e:Throwable){
                runOnUiThread{
                    if(ready){
                        busy=false;render()
                        alert("未保存照片",(e as? PhotoProblem)?.message?:"模型加载失败，请确认设备可用内存后重试。")
                    }
                }
            }
        }
    }
    private fun analyze(book:Catalog,old:Role?,uri:Uri,before:Uri?){
        val name=pendingName
        val status=loading(if(before==null)"正在读取视频…" else "正在比对原照与美颜照…")
        val parent=status.parent as LinearLayout
        fun active()=ready && parent.parent===root
        fun closePicker(){picker?.close();picker=null;cancelImport=null}
        fun discard(){closePicker();busy=false;render()}
        fun showPicker(){
            root.removeAllViews()
            root.addView(requireNotNull(picker),FrameLayout.LayoutParams(dp(540).coerceAtMost(resources.displayMetrics.widthPixels),F,Gravity.CENTER))
            cancelImport=requireNotNull(picker)::requestExit
        }
        fun review(title:String,hint:String,back:()->Unit=::discard):RoleReview{
            root.removeAllViews()
            val page=RoleReview(this,title,hint,back)
            root.addView(page,FrameLayout.LayoutParams(minOf(dp(520),resources.displayMetrics.widthPixels),F,Gravity.CENTER))
            cancelImport=back
            return page
        }
        fun commit(data:Enrollment){
            closePicker()
            save(book,book.save(data.role,old==null),images=data.images)
        }
        val job=worker.submit{
            try{
                if(before!=null){
                    val data=RoleImport.pair(applicationContext,requireNotNull(old),before,uri)
                    runOnUiThread{if(active()){
                        review("配对学习 · $name","请核对左侧原照和右侧美颜照。下方为估算的主要变化，实际效果会随姿势自动调整。")
                            .pair(data.role.pairs.last(),data.images){commit(data)}
                    }}
                }else{
                    val source=VideoSource.open(applicationContext,uri)
                    val plan=if(source.reusable)ScanHistory(noBackupFilesDir,source.id).last(source.duration) else null
                    runOnUiThread{if(active()){
                        picker=VideoPicker(this,source,plan,old,book,worker,::discard){draft->
                            val hint=if(old==null)"最先勾选的照片是基准。换人物时请先清空勾选。"
                                else "只保留与该角色匹配的清晰角度。"
                            review("视频选片 · $name",hint+" 点头像查看整帧，勾选后确认保存。",::showPicker)
                                .choices(draft){selection->
                                    try{
                                        val data=RoleImport.fromChoices(name,old,selection)
                                        recentVideo=source
                                        commit(data)
                                    }
                                    catch(e:PhotoProblem){alert("请调整勾选",e.message?:"参考照不匹配")}
                                }
                        }
                        showPicker()
                    }}
                }
            }catch(_:InterruptedException){ /* Cancel or activity destruction. */ }
            catch(e:Throwable){
                runOnUiThread{if(active()){
                    discard()
                    alert("未保存",(e as? PhotoProblem)?.message?:"无法分析，请换用本机可读取的文件。")
                }}
            }
        }
        cancelImport={job.cancel(true);discard()}
        parent.gap(18)
        parent.put(label("取消",15,accent,true).tap(plum){cancelImport?.invoke()},120,46)
    }
    private fun loading(message:String):TextView {
        busy=true;root.removeAllViews()
        val panel=row(true)
        root.addView(panel,FrameLayout.LayoutParams(F,F))
        panel.put(ProgressBar(this),36,36);panel.gap(18)
        return panel.put(label(message,15,paper,true))
    }
    private fun save(base:Catalog?,next:Catalog,errors:List<String> = emptyList(),
                     images:Map<java.util.UUID,ByteArray> = emptyMap()){
        loading("正在本机保存…")
        RoleStore.update(base,next,images){ok->
            if(ready){
                busy=false;render()
                if(!ok)alert("未保存","请确认设备存储空间充足，然后重试。")
                else if(errors.isNotEmpty())alert("已保存有效照片，以下照片未添加",errors.joinToString("\n"))
            }
        }
    }
}
