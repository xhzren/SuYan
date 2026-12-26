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
    private val captureCrop=414
    private val inPlace=415
    private val rootPriority=416
    var mode=Sharing.SCREEN_REGION
    fun open(){
        if(OverlayService.active){
            AlertDialog.Builder(host).setTitle("悬浮美颜正在运行")
                .setMessage("可以在悬浮窗内调节美颜，也可以在这里结束共享。")
                .setPositiveButton("结束共享"){_,_->host.stopService(Intent(host,OverlayService::class.java))}
                .setNegativeButton("继续使用",null).show()
            return
        }
        val dialog=AlertDialog.Builder(host).setTitle("悬浮美颜")
            .setNegativeButton("取消",null)
        if(Build.VERSION.SDK_INT>=34){
            dialog.setItems(arrayOf("高清稳定模式  ·  免 Root","框选区域  ·  单个应用，可全屏","单个应用  ·  直接预览",
                "兼容框选  ·  共享整个屏幕","高清稳定模式  ·  Root 线程调度")){_,index->
                when(index){
                    0->explainLayer(Sharing.IN_PLACE)
                    1->explainApp(Sharing.APP_REGION)
                    2->explainApp(Sharing.APP)
                    3->explainDisplay()
                    4->explainLayer(Sharing.ROOT_PRIORITY)
                }
            }.show()
        }else explainDisplay()
    }

    private fun explainLayer(choice:Sharing){
        val root=choice==Sharing.ROOT_PRIORITY
        val extra=if(root)"本次会请求 su，仅提高映柔渲染线程的调度优先级。拒绝或不可用时自动用免 Root 模式。\n\n" else ""
        AlertDialog.Builder(host).setTitle(if(root)"Root 线程调度" else "高清稳定模式 · 免 Root")
            .setMessage(extra+"下一步只共享播放视频的单个应用，请勿选整个屏幕。请使用全屏应用，避免分屏或小窗。\n\n"+
                "按共享尺寸显示完整画面，有人脸时自动美颜。画面仅在本机处理。预览会挡住原应用的触控。轻点画面返回原应用，点悬浮球恢复预览，长按可换风格或结束共享。暂停预览仍保留授权。")
            .setPositiveButton(if(root)"同意并选择应用" else "选择应用"){_,_->begin(choice)}
            .setNegativeButton("取消",null).show()
    }

    private fun explainApp(choice:Sharing){
        val instructions=if(choice.framed)
            "播放后点悬浮条的「框选」，拖出选框，调整好边界后点「确认」。预览的 × 返回框选条，悬浮条的 × 结束共享。"
            else "点画面进入全屏，轻点唤出控制栏。点 × 结束共享。"
        AlertDialog.Builder(host).setTitle(if(choice.framed)"应用内框选" else "单个应用")
            .setMessage("下一步请只共享播放视频的应用，才能全屏美颜。如果系统只支持整个屏幕，请取消并选「兼容框选」。\n\n"+
                instructions+"画面仅在本机处理，不保存、不上传。受保护的内容可能黑屏。")
            .setPositiveButton("选择应用"){_,_->begin(choice)}
            .setNegativeButton("取消",null).show()
    }

    private fun explainDisplay(){
        AlertDialog.Builder(host).setTitle("框选区域")
            .setMessage("此模式会共享整个屏幕。切到视频 App，点悬浮条「框选」，拖出选框，调整好边界后点「确认」。为避免重复录入预览，净屏时只在选区外放大。\n\n预览的 × 返回框选条。点悬浮条的 × 或通知中的停止才会结束共享。画面不保存、不上传。受保护的视频可能黑屏。")
            .setPositiveButton("框选区域"){_,_->begin(Sharing.SCREEN_REGION)}
            .setNegativeButton("取消",null).show()
    }

    private fun begin(choice:Sharing){
        mode=choice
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
            val prompt=if(!mode.appOnly && Build.VERSION.SDK_INT>=34)
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else manager.createScreenCaptureIntent()
            host.startActivityForResult(prompt,when(mode){
                Sharing.APP->captureApp
                Sharing.APP_REGION->captureCrop
                Sharing.IN_PLACE->inPlace
                Sharing.ROOT_PRIORITY->rootPriority
                Sharing.SCREEN_REGION->captureArea
            })
        }.onFailure{toast("当前系统不支持屏幕共享")}
    }

    fun result(code:Int,result:Int,data:Intent?){
        when(code){
            overlay-> if(Settings.canDrawOverlays(host))afterOverlay() else toast("未开启悬浮窗权限")
            captureApp,captureArea,captureCrop,inPlace,rootPriority->{
                if(result!=Activity.RESULT_OK || data==null){toast("已取消屏幕共享");return}
                if(!Settings.canDrawOverlays(host)){toast("悬浮窗权限已关闭");return}
                runCatching{
                    val granted=when(code){
                        inPlace->Sharing.IN_PLACE
                        rootPriority->Sharing.ROOT_PRIORITY
                        captureCrop->Sharing.APP_REGION
                        captureApp->Sharing.APP
                        else->Sharing.SCREEN_REGION
                    }
                    host.startForegroundService(Intent(host,OverlayService::class.java)
                        .putExtra("grant",data).putExtra("sharing",granted.name))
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
