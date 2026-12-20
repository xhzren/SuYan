package cn.lumina.player

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast

// Only the visible activity requests consent. Never persist or replay a grant.
@Suppress("DEPRECATION")
internal class OverlayLaunch(private val host:Activity) {
    private val overlay=410
    private val notifications=411
    private val captureApp=412
    private val captureArea=413
    var single=false
    fun open(){
        if(OverlayService.active){
            AlertDialog.Builder(host).setTitle("悬浮美颜正在运行")
                .setMessage("可以在悬浮窗内调节美颜，也可以在这里结束共享。")
                .setPositiveButton("结束共享"){_,_->host.stopService(Intent(host,OverlayService::class.java))}
                .setNegativeButton("继续使用",null).show()
            return
        }
        val supportsApp=Build.VERSION.SDK_INT>=34
        val text=if(supportsApp)
            "推荐选「单个应用」，在系统弹窗中只共享播放视频的 App。若系统只能共享整个屏幕，请改用「框选区域」。\n\n"
            else ""
        val dialog=AlertDialog.Builder(host).setTitle("悬浮美颜")
            .setMessage(text+"框选区域会共享整个屏幕。先切到视频 App，再点悬浮条的「框选」，拖出视频范围，给预览留出一侧空位。\n\n画面只在本机实时处理，不保存、不上传。受保护的视频可能黑屏。点 × 或通知中的停止即可结束。")
            .setNegativeButton("取消",null)
        if(supportsApp){
            dialog.setPositiveButton("单个应用"){_,_->begin(true)}
            dialog.setNeutralButton("框选区域"){_,_->begin(false)}
        }else dialog.setPositiveButton("框选区域"){_,_->begin(false)}
        dialog.show()
    }

    private fun begin(app:Boolean){
        single=app
        if(Settings.canDrawOverlays(host)){afterOverlay();return}
        toast("请允许映柔显示在其他应用上层，完成后返回")
        runCatching{
            host.startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:"+host.packageName)),overlay)
        }.onFailure{toast("请在系统设置中为映柔开启悬浮窗权限")}
    }

    private fun afterOverlay(){
        if(Build.VERSION.SDK_INT>=33 &&
            host.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            host.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),notifications)
        }else askCapture()
    }

    fun permissions(code:Int){
        if(code==notifications)askCapture()
    }
    private fun askCapture(){
        runCatching{
            val manager=host.getSystemService(MediaProjectionManager::class.java)
            val prompt=if(!single && Build.VERSION.SDK_INT>=34)
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else manager.createScreenCaptureIntent()
            host.startActivityForResult(prompt,if(single)captureApp else captureArea)
        }.onFailure{toast("当前系统不支持屏幕共享")}
    }

    fun result(code:Int,result:Int,data:Intent?){
        when(code){
            overlay-> if(Settings.canDrawOverlays(host))afterOverlay() else toast("未开启悬浮窗权限")
            captureApp,captureArea->{
                if(result!=Activity.RESULT_OK || data==null){toast("已取消屏幕共享");return}
                if(!Settings.canDrawOverlays(host)){toast("悬浮窗权限已关闭");return}
                runCatching{
                    host.startForegroundService(Intent(host,OverlayService::class.java)
                        .putExtra("grant",data).putExtra("single",code==captureApp))
                }.onFailure{toast("无法启动悬浮美颜，请从映柔首页重试")}
            }
        }
    }
    private fun toast(msg:String)=Toast.makeText(host,msg,Toast.LENGTH_SHORT).show()
}

internal fun SharedPreferences.saveLook(name:String,controls:Controls,levels:MakeupLevels){
    edit().apply {
        controls.look.values().forEachIndexed{i,v->putFloat("v"+i,v)}
        putString("finish",controls.look.finish.name);remove("nativeCurve")
        for(slot in MakeupSlot.entries)putString(slot.preference,controls.look.makeup[slot].name)
        levels.save{key,value->putInt(key,value)}
        putBoolean("on",controls.on);putString("preset",name);putInt("lookVersion",6);putInt("amount",controls.amount)
    }.apply()
}
