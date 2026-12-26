package cn.lumina.player

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.InputFilter
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*

/** A bounded, scrolling form. The action row always owns its height, including
 * when a landscape keyboard leaves room for just one field. */
internal class CapturePanel(ctx:Context,frame:Bitmap,choices:List<String>,selected:Int,
                            cancel:()->Unit,onSave:(CapturePanel)->Unit):LinearLayout(ctx) {
    private val body=ctx.row(true)
    private val fields=ctx.row()
    private val form=ctx.row(true)
    private val preview=ImageView(ctx)
    val picker=Spinner(ctx,Spinner.MODE_DROPDOWN)
    val input=EditText(ctx)
    val save=ctx.label("确认保存",15,ink,true).apply{setHorizontallyScrolling(false)}
    private var wide:Boolean?=null

    init{
        orientation=VERTICAL
        background=ctx.shape(ink,24,0x24ffffff)
        clipToOutline=true
        val pad=ctx.dp(18)
        val scroll=ScrollView(ctx).apply{
            addView(body,F,W)
            isVerticalScrollBarEnabled=false
            overScrollMode=OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        put(scroll,F,W,1f)
        body.setPadding(pad,ctx.dp(14),pad,ctx.dp(10))
        body.put(ctx.row().apply{
            put(ctx.label("采集身份照",20,paper,true).apply{gravity=Gravity.START or Gravity.CENTER_VERTICAL},0,W,1f)
            put(ctx.label("原片",12,accent,true).apply{setHorizontallyScrolling(false);background=ctx.shape(plum,10)},52,28)
        },F,W)
        body.gap(10)
        body.put(fields,F,W)
        fields.put(preview.apply{
            background=ctx.shape(Color.BLACK,15)
            clipToOutline=true
            scaleType=ImageView.ScaleType.FIT_CENTER
            contentDescription="当前原片画面"
            setImageBitmap(frame)
        })
        fields.put(form)
        form.put(ctx.label("保存到",13,dim).apply{gravity=Gravity.START},F,W)
        form.gap(7)
        form.put(FrameLayout(ctx).apply{
            background=ctx.shape(tile,14,0x20ffffff)
            addView(picker.apply{
                background=null
                contentDescription="选择角色"
                setPadding(ctx.dp(4),0,ctx.dp(38),0)
                setPopupBackgroundDrawable(ctx.shape(tile,14))
                adapter=object:ArrayAdapter<String>(ctx,android.R.layout.simple_spinner_item,choices){
                    private fun item(position:Int)=ctx.label(choices[position],15).apply{
                        gravity=Gravity.START or Gravity.CENTER_VERTICAL
                        setPadding(ctx.dp(12),0,ctx.dp(12),0)
                        minimumHeight=ctx.dp(48)
                    }
                    override fun getView(position:Int,convertView:View?,parent:ViewGroup)=item(position)
                    override fun getDropDownView(position:Int,convertView:View?,parent:ViewGroup)=item(position).apply{
                        if(position==picker.selectedItemPosition)setTextColor(accent)
                    }
                }
                setSelection(selected)
            },F,F)
            addView(ctx.symbol("next","",dim,17).apply{
                rotation=90f
                importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
            },FrameLayout.LayoutParams(ctx.dp(44),F,Gravity.END))
        },F,50)
        form.put(input.apply{
            setSingleLine()
            filters=arrayOf(InputFilter.LengthFilter(32))
            imeOptions=EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setText("角色 ${choices.size}");hint="新角色名称"
            contentDescription=hint
            setTextColor(paper);setHintTextColor(dim);textSize=15f
            background=ctx.shape(tile,14,0x70c3a7ff)
            setPadding(ctx.dp(16),0,ctx.dp(12),0)
            setSelectAllOnFocus(true)
            visibility=if(selected==0)VISIBLE else GONE
        },F,50).also{(it.layoutParams as LayoutParams).topMargin=ctx.dp(10)}
        picker.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(p:AdapterView<*>,v:View?,i:Int,id:Long){
                if(i!=0 && input.hasFocus()){
                    ctx.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken,0)
                    input.clearFocus()
                }
                input.visibility=if(i==0)VISIBLE else GONE
            }
            override fun onNothingSelected(p:AdapterView<*>){}
        }
        body.gap(8)
        body.put(ctx.label("请使用本人或已获授权的单人画面。保存后自动选用。",12,dim).apply{
            isSingleLine=false
            gravity=Gravity.START
            setLineSpacing(ctx.dp(2).toFloat(),1f)
        },F,W)
        put(ctx.row().apply{
            setPadding(pad,ctx.dp(4),pad,ctx.dp(12))
            put(ctx.label("取消",15).apply{setHorizontallyScrolling(false)}.tap(tile,16){cancel()},0,48,1f)
            gap(12)
            put(save.tap(accent,16){onSave(this@CapturePanel)},0,48,1.5f)
        },F,W)
    }

    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
        val available=MeasureSpec.getSize(widthMeasureSpec)
        val split=available>=context.dp(520)
        if(wide!=split){
            wide=split
            fields.orientation=if(split)HORIZONTAL else VERTICAL
            preview.layoutParams=LayoutParams(if(split)0 else F,context.dp(if(split)136 else 174),if(split)1f else 0f)
            form.layoutParams=if(split)LayoutParams(0,W,1f).apply{leftMargin=context.dp(18)}
                else LayoutParams(F,W).apply{topMargin=context.dp(14)}
        }
        val width=minOf(available,context.dp(if(split)620 else 396))
        super.onMeasure(MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY),heightMeasureSpec)
    }
}

// The frame stays in memory until confirmation. Only the usual encrypted
// thumbnail and measurements are persisted after successful single-face import.
@Suppress("DEPRECATION")
internal fun Activity.captureDialog(frame:Bitmap):Dialog? {
    fun message(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    val book=RoleStore.book
    if(book==null){message("请先打开角色库，确认能正常读取");return null}
    val dialog=Dialog(this,android.R.style.Theme_Material_NoActionBar)
    fun save(panel:CapturePanel){
        val input=panel.input
        val old=book.roles.getOrNull(panel.picker.selectedItemPosition-1)
        val name=old?.name?:input.text.toString().trim()
        if(old==null && (name.isBlank() || book.roles.any{it.name==name})){
            input.requestFocus()
            input.error="请输入不重复的角色名称";return
        }
        if(old==null && book.roles.size>=100){message("角色库已满");return}
        if(old!=null && old.photos.size>=MAX_PHOTOS && old.photos.all{it.info!=null}){
            message("身份照已满，请先移除一张");return
        }
        panel.save.isEnabled=false
        dialog.dismiss()
        message("正在本机分析单人画面…")
        val app=applicationContext
        Thread({
            val result=runCatching{RoleImport.enroll(app,emptyList(),old,name,frame=frame){}}
            runOnUiThread{
                result.onSuccess{data->
                    RoleStore.update(book,book.save(data.role,true),data.images){ok->
                        if(!isDestroyed)message(if(ok)"已加入并选用「$name」" else "角色库变化或写入失败，请重试")
                    }
                }.onFailure{
                    if(!isDestroyed)message((it as? PhotoProblem)?.message?:"未能分析画面，请换一帧重试")
                }
            }
        },"RoleFrame").start()
    }

    val panel=CapturePanel(dialog.context,frame,listOf("新建角色")+book.roles.map{it.name},
        book.roles.indexOfFirst{it.id==book.selected}+1,dialog::cancel,::save)
    val root=FrameLayout(this)
    root.addView(panel,FrameLayout.LayoutParams(W,W,Gravity.CENTER))
    val window=requireNotNull(dialog.window)
    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    window.setDimAmount(.64f)
    window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
        WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
    if(Build.VERSION.SDK_INT>=30)window.setDecorFitsSystemWindows(false)
    root.setOnApplyWindowInsetsListener{v,insets->
        val h=dp(14);val y=dp(8)
        if(Build.VERSION.SDK_INT>=30){
            val i=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(i.left+h,i.top+y,i.right+h,i.bottom+y)
        }else v.setPadding(h,y,h,y)
        insets
    }
    dialog.setContentView(root)
    window.setLayout(F,F)
    dialog.show()
    return dialog
}
