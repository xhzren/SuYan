package cn.lumina.player

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowInsets
import android.widget.LinearLayout
import cn.lumina.plugin.Capability

@Suppress("DEPRECATION")
internal fun Activity.pluginLayout(): LinearLayout {
    val root = row(true).apply { setBackgroundColor(ink) }
    setContentView(root)
    if (Build.VERSION.SDK_INT >= 30) {
        window.setDecorFitsSystemWindows(false)
        root.setOnApplyWindowInsetsListener { view, insets ->
            val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        root.requestApplyInsets()
    }
    return root
}

internal fun LinearLayout.pluginBar(title: String, back: () -> Unit): LinearLayout {
    val bar = put(context.row(), F, 58)
    bar.put(context.symbol("back", "返回").tap(action = back), 52, 48)
    bar.put(context.label(title, 19, paper, true).apply { gravity = Gravity.CENTER_VERTICAL }, 0, 48, 1f)
    return bar
}

/** Reuse the existing settings and consent UI without adding plugin cases to MainActivity. */
@Suppress("DEPRECATION")
class PluginPanelActivity : Activity() {
    private val overlay by lazy { OverlayLaunch(this) }
    private val sharingChanged: () -> Unit = { showOverlay() }
    private val sharing get() = intent.getStringExtra("panel") == Capability.OVERLAY.name

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (sharing) {
            Sharing.entries.find { it.name == state?.getString("mode") }?.let { overlay.mode = it }
            return
        }
        val section = when (intent.getStringExtra("panel")) {
            Capability.BUFFER.name -> AppPage.BUFFER
            Capability.CAPTURE.name -> AppPage.CAPTURE
            Capability.DEBUG.name -> AppPage.DEBUG
            else -> return finish()
        }
        val root = pluginLayout()
        root.pluginBar(section.title, ::finish)
        root.put(DebugPanel(this, section = section) { finish() }, F, 0, 1f)
    }

    override fun onStart() {
        super.onStart()
        if (sharing) {
            OverlayService.observers.add(sharingChanged)
            showOverlay()
        }
    }

    override fun onStop() {
        if (sharing) OverlayService.observers.remove(sharingChanged)
        super.onStop()
    }

    private fun showOverlay() {
        val root = pluginLayout()
        root.pluginBar("插件中心", ::finish)
        overlay.page(root)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        if (sharing) out.putString("mode", overlay.mode.name)
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (sharing) overlay.permissions(code)
    }
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (sharing) overlay.result(code, result, data)
    }
}
