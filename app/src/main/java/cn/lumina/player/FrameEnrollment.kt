package cn.lumina.player

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.text.InputFilter
import android.view.View
import android.view.WindowManager
import android.widget.*

// The frame stays in memory until confirmation. Only the usual encrypted
// thumbnail and measurements are persisted after successful single-face import.
internal fun Activity.captureDialog(frame:Bitmap){
    fun message(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    val book=RoleStore.book?:return message("请先打开角色库，确认能正常读取")
    val choices=listOf("新建角色")+book.roles.map{it.name}
    val content=row(true).apply{setPadding(dp(20),0,dp(20),dp(12))}
    val preview=content.put(ImageView(this).apply{
        scaleType=ImageView.ScaleType.FIT_CENTER
        setImageBitmap(frame)
    },F,158)
    val picker=content.put(Spinner(this).apply{
        adapter=ArrayAdapter(context,android.R.layout.simple_spinner_dropdown_item,choices)
    },F,52)
    val input=content.put(EditText(this).apply{
        setSingleLine();filters=arrayOf(InputFilter.LengthFilter(32))
        setText("角色 ${book.roles.size+1}");hint="新角色名称"
    },F,48)
    picker.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
        override fun onItemSelected(p:AdapterView<*>,v:View?,i:Int,id:Long){
            input.visibility=if(i==0)View.VISIBLE else View.GONE
        }
        override fun onNothingSelected(p:AdapterView<*>){}
    }
    picker.setSelection(book.roles.indexOfFirst{it.id==book.selected}+1)
    val dialog=AlertDialog.Builder(this).setTitle("从原片采集身份照")
        .setMessage("仅用于本人或已获授权的单人画面。保存后自动选用该角色。")
        .setView(ScrollView(this).apply{addView(content,F,W)})
        .setNegativeButton("取消",null).setPositiveButton("保存",null).create()
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.show()
    val save=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    save.setOnClickListener{
        val old=book.roles.getOrNull(picker.selectedItemPosition-1)
        val name=old?.name?:input.text.toString().trim()
        if(old==null && (name.isBlank() || book.roles.any{it.name==name})){
            input.error="请输入不重复的角色名称";return@setOnClickListener
        }
        if(old==null && book.roles.size>=100){message("角色库已满");return@setOnClickListener}
        if(old!=null && old.photos.size>=MAX_PHOTOS && old.photos.all{it.info!=null}){
            message("身份照已满，请先移除一张");return@setOnClickListener
        }
        save.isEnabled=false
        preview.setImageDrawable(null)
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
}
