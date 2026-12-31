package cn.lumina.player

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.provider.Settings
import android.util.Log
import android.view.*
import android.widget.Toast

internal interface OverlaySession {
    fun start()
    fun close()
    fun resizeApp(w:Int,h:Int)
    fun visibility(shown:Boolean)
    fun rotate()
    fun refresh()
}

@Suppress("DEPRECATION")
class OverlayService:Service() {
    companion object {
        internal val observers=mutableSetOf<()->Unit>()
        var active=false
            private set(value){
                if(field==value)return
                field=value
                observers.toList().forEach{it()}
            }
        private const val COMPARE="cn.lumina.player.COMPARE_PROJECTION"
        private const val STOP="cn.lumina.player.STOP_PROJECTION"
        private const val CHANNEL="floating_beauty"
    }
    private val main=Handler(Looper.getMainLooper())
    private var projection:MediaProjection?=null
    private var display:VirtualDisplay?=null
    private var overlay:OverlaySession?=null
    private var listening=false
    private var stopping=false
    private lateinit var notification:Notification.Builder
    private lateinit var stopAction:Notification.Action
    private var compareIntent:PendingIntent?=null
    private val lock=object:BroadcastReceiver(){
        override fun onReceive(context:Context,intent:Intent){if(intent.action==Intent.ACTION_SCREEN_OFF)end()}
    }
    private val callback=object:MediaProjection.Callback(){
        override fun onStop()=end()
        override fun onCapturedContentResize(width:Int,height:Int){
            if(width>0 && height>0)guard{overlay?.resizeApp(width,height)}
        }
        override fun onCapturedContentVisibilityChanged(isVisible:Boolean){
            guard{overlay?.visibility(isVisible)}
        }
    }
    private val checkWindow=object:Runnable{
        override fun run(){
            if(stopping)return
            if(!Settings.canDrawOverlays(this@OverlayService)){end();return}
            guard{overlay?.refresh()}
            if(!stopping)main.postDelayed(this,500)
        }
    }
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action==STOP || intent==null){end();return START_NOT_STICKY}
        if(intent.action==COMPARE){
            if(!stopping && compareIntent!=null)guard{(overlay as? OverlayWindow)?.compareFromTouch()}
            if(projection==null)stopSelf(startId)
            return START_NOT_STICKY
        }
        if(stopping || projection!=null)return START_NOT_STICKY
        val grant=intent.getParcelableExtra<Intent>("grant")
        if(grant==null || !Settings.canDrawOverlays(this)){end();return START_NOT_STICKY}
        val sharing=Sharing.entries.find{it.name==intent.getStringExtra("sharing")}
        if(sharing==null || (sharing.appOnly && Build.VERSION.SDK_INT<34)){end();return START_NOT_STICKY}
        guard {
            // Android 14 requires this order and only one display per grant.
            foreground(sharing.appOnly)
            val p=checkNotNull(getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(Activity.RESULT_OK,grant))
            projection=p
            p.registerCallback(callback,main)
            val filter=IntentFilter(Intent.ACTION_SCREEN_OFF)
            if(Build.VERSION.SDK_INT>=33)registerReceiver(lock,filter,RECEIVER_NOT_EXPORTED)
            else registerReceiver(lock,filter)
            listening=true
            val context=if(Build.VERSION.SDK_INT>=30){
                val screen=getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
                createDisplayContext(screen).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,null)
            }else this
            active=true
            overlay=if(sharing.inPlace)
                InPlaceOverlay(context,sharing,::connect,::disconnect,::end,::guard)
            else OverlayWindow(context,sharing,::connect,::disconnect,::end,::guard,::touchStatus)
            overlay?.start()
            main.post(checkWindow)
        }
        return START_NOT_STICKY
    }

    private fun foreground(single:Boolean){
        val nm=getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL,"悬浮美颜",NotificationManager.IMPORTANCE_LOW))
        val stop=PendingIntent.getService(this,0,Intent(this,OverlayService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        stopAction=Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,"停止共享",stop).build()
        notification=Notification.Builder(this,CHANNEL)
            .setSmallIcon(R.drawable.ic_projection)
            .setContentTitle("映柔 · 悬浮美颜")
            .setContentText(if(single)"正在处理共享画面，点此停止" else "正在共享整个屏幕，点此停止")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(stop)
            .addAction(stopAction)
            .apply{if(Build.VERSION.SDK_INT>=31)setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)}
        if(Build.VERSION.SDK_INT>=29)startForeground(71,notification.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(71,notification.build())
    }

    private fun touchStatus(enabled:Boolean){
        compareIntent?.cancel()
        compareIntent=null
        if(stopping || !active)return
        if(enabled){
            val pending=PendingIntent.getService(this,1,Intent(this,OverlayService::class.java).setAction(COMPARE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
            compareIntent=pending
            val compare=Notification.Action.Builder(android.R.drawable.ic_menu_view,"开启对比",pending).build()
            notification.setActions(compare,stopAction)
        }else notification.setActions(stopAction)
        val text=if(enabled)"触控透传中，使用系统返回可恢复控制栏" else "正在处理共享画面，点此停止"
        val notice=notification.setContentText(text).build()
        val manager=getSystemService(NotificationManager::class.java)
        if(manager.areNotificationsEnabled())manager.notify(71,notice)
    }
    private fun connect(input:CaptureInput,surface:Surface){
        if(stopping)return
        val dpi=resources.displayMetrics.densityDpi
        val vd=display
        if(vd==null){
            display=checkNotNull(projection?.createVirtualDisplay("Lumina preview",input.bufferW,input.bufferH,
                dpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,surface,null,main))
        }else{
            val mode=vd.display.mode
            if(mode.physicalWidth!=input.bufferW || mode.physicalHeight!=input.bufferH)
                vd.resize(input.bufferW,input.bufferH,dpi)
            vd.surface=surface
        }
    }
    private fun disconnect(){display?.surface=null}
    private fun guard(action:()->Unit){
        if(stopping)return
        try {action()} catch(e:Exception){
            Log.e("Lumina","Floating preview unavailable",e)
            Toast.makeText(this,"无法显示悬浮美颜，请检查系统授权后重新启动",Toast.LENGTH_LONG).show()
            end()
        }
    }
    override fun onConfigurationChanged(config:Configuration){
        super.onConfigurationChanged(config)
        guard{overlay?.rotate()}
    }
    private fun end(){
        if(stopping)return
        stopping=true
        cleanUp()
        stopSelf()
    }
    private fun cleanUp(){
        active=false
        main.removeCallbacksAndMessages(null)
        if(listening){unregisterReceiver(lock);listening=false}
        val p=projection
        projection=null
        p?.unregisterCallback(callback)
        runCatching{display?.release()}
        display=null
        runCatching{p?.stop()}
        overlay?.close()
        overlay=null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }
    override fun onDestroy(){
        if(!stopping){stopping=true;cleanUp()}
        super.onDestroy()
    }
}
