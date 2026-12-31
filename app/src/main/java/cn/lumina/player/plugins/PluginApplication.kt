package cn.lumina.player

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.Gravity
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import cn.lumina.host.PluginRuntime
import cn.lumina.plugin.Capability
import cn.lumina.plugins.builtIns

/** Registration belongs to the plugin host. The playback activity never calls plugin code. */
class PluginApplication : Application(), Application.ActivityLifecycleCallbacks {
    private val sessions = mutableMapOf<Activity, PlayerMount>()

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity !is MainActivity) return
        detach(activity)
        runCatching {
            val store = AndroidPluginStore(activity)
            if (!store.hasGrants()) return
            val runtime = PluginRuntime(builtIns(), store, PluginAdapter(activity))
            val entry = runtime.entries.singleOrNull {
                Capability.PLAYER_CAPTIONS in it.plugin.capabilities && runtime.enabled(it)
            } ?: return
            val root = activity.findViewById<FrameLayout>(android.R.id.content)
                .getChildAt(0) as? FrameLayout ?: return
            val mount = PlayerMount(activity, root, CaptionContribution(activity, runtime, entry))
            sessions[activity] = mount
            mount.attach()
        }.onFailure { detach(activity) }
    }

    private fun detach(activity: Activity) { sessions.remove(activity)?.close() }
    override fun onActivityPaused(activity: Activity) = detach(activity)
    override fun onActivityDestroyed(activity: Activity) = detach(activity)
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
}

// The existing activity exposes no session API. Limit reflection to one app-owned
// field, checked by type, never by an obfuscated name. No writes or method hooks.
internal object PlaybackBinding {
    val field by lazy {
        MainActivity::class.java.declaredFields.singleOrNull { it.type == ExoPlayer::class.java }
            ?.apply { isAccessible = true }
    }
    fun read(activity: MainActivity) = field?.get(activity) as? Player
}

/** Reconcile on layout: rotation, opening the editor and buffer changes rebuild the bars. */
private class PlayerMount(
    private val activity: MainActivity,
    private val root: FrameLayout,
    private val contribution: CaptionContribution
) : ViewTreeObserver.OnGlobalLayoutListener {
    private var closed = false
    private var scheduled = false
    private val refresh = Runnable {
        scheduled = false
        if (!closed) runCatching { bind() }.onFailure { close() }
    }

    fun attach() {
        root.viewTreeObserver.addOnGlobalLayoutListener(this)
        onGlobalLayout()
    }

    override fun onGlobalLayout() {
        if (!scheduled && !closed) {
            scheduled = true
            root.post(refresh)
        }
    }

    private fun bind() {
        val player = PlaybackBinding.read(activity)
        if (player == null || !contribution.authorized()) return contribution.unmount()
        var top: LinearLayout? = null
        var bottom: LinearLayout? = null
        for (i in 0 until root.childCount) {
            val bar = root.getChildAt(i) as? LinearLayout ?: continue
            val params = bar.layoutParams as? FrameLayout.LayoutParams ?: continue
            when (params.gravity and Gravity.VERTICAL_GRAVITY_MASK) {
                Gravity.TOP -> if (bar.orientation == LinearLayout.HORIZONTAL) top = bar
                Gravity.BOTTOM -> if (bar.orientation == LinearLayout.VERTICAL) bottom = bar
            }
        }
        if (top == null || bottom == null) return contribution.unmount()
        contribution.mount(player, root, top, bottom)
    }

    fun close() {
        if (closed) return
        closed = true
        root.removeCallbacks(refresh)
        if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnGlobalLayoutListener(this)
        contribution.close()
    }
}
