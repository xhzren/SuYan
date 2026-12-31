package cn.lumina.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.widget.EditText
import cn.lumina.host.HostFeatures
import cn.lumina.host.PluginStore
import cn.lumina.plugin.*
import cn.lumina.speech.SpeechActivity
import java.net.URI

internal class AndroidPluginStore(private val context: Context) : PluginStore {
    private val grants = context.getSharedPreferences("plugins.enabled", Context.MODE_PRIVATE)
    private fun settings(id: String) = context.getSharedPreferences("plugins.options.$id", Context.MODE_PRIVATE)
    fun hasGrants() = grants.all.isNotEmpty()
    override fun grant(id: String) = grants.getString(id, null)
    override fun grant(id: String, value: String?) = grants.edit().putString(id, value).apply()
    override fun options(id: String) = settings(id).all.mapNotNull { (k, v) ->
        (v as? Int)?.let { k to it }
    }.toMap()
    override fun save(id: String, key: String, value: Int) = settings(id).edit().putInt(key, value).apply()
    override fun reset(id: String) = settings(id).edit().clear().apply()
}

internal fun Command.Recipe.resolveLook(): Pair<String, Controls> {
    val base = requireNotNull(Look.looks[style])
    require(amount in 0..100)
    val adjusted = base.values()
    for ((name, value) in values) {
        val knob = Knob.valueOf(name)
        require(value in knob.min..knob.max)
        val slot = MakeupSlot.forKnob(knob)
        require(value == 0 || slot == null || base.makeup[slot].code != 0)
        adjusted[knob.ordinal] = value / 100f
    }
    val look = Look.from(adjusted, base.finish, base.makeup)
    return (if (values.isEmpty()) style else "自定") to Controls(look, amount = amount)
}

internal fun validPluginStream(url: String) = runCatching {
    require(url.length in 1..2048 && url.none { it.isWhitespace() || it.isISOControl() })
    val uri = URI(url)
    uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
        (uri.port == -1 || uri.port in 1..65535)
}.getOrDefault(false)

/** The only command bindings. Plugins cannot receive the activity, picker result or permissions. */
@Suppress("DEPRECATION")
internal class PluginAdapter(private val activity: Activity) : HostFeatures {
    private val looks get() = activity.getSharedPreferences("looks", Context.MODE_PRIVATE)
    override fun styles() = Look.looks.keys.toList()
    override fun status() = Status(Look.restore(looks.all).first, looks.getInt("amount", 100),
        looks.getBoolean("on", true), OverlayService.active, activity.localBufferSeconds())

    override fun invoke(command: Command) {
        when (command) {
            is Command.Transcribe -> SpeechActivity.open(activity, command.language.code)
            is Command.Recipe -> confirmRecipe(command)
            is Command.Stream -> promptStream(command.url)
            is Command.Open -> when (command.capability) {
                Capability.TRANSLATE -> activity.startActivity(Intent(activity, TranslationModelActivity::class.java))
                Capability.LOCAL -> activity.startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), PICK)
                Capability.PLAYER -> player()
                Capability.ROLES -> activity.startActivity(Intent(activity, RoleActivity::class.java))
                Capability.BUFFER, Capability.CAPTURE, Capability.DEBUG, Capability.OVERLAY ->
                    activity.startActivity(Intent(activity, PluginPanelActivity::class.java)
                        .putExtra("panel", command.capability.name))
                else -> error("没有此页面")
            }
        }
    }

    fun picked(code: Int, result: Int, data: Intent?) {
        if (code != PICK || result != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        if (uri.scheme != "content" || uri.authority.isNullOrBlank()) return
        runCatching {
            activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        player(uri)
    }

    private fun player(uri: Uri? = null) {
        // The standard activity is recreated from the latest saved settings. Avoid stacking
        // a second, stale player behind it after a confirmed recipe or a new video.
        val intent = Intent(activity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (uri != null) intent.setAction(Intent.ACTION_VIEW).setData(uri)
        if (uri?.scheme == "content") intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(intent)
    }

    private fun confirmRecipe(recipe: Command.Recipe) {
        val (name, controls) = recipe.resolveLook()
        val summary = recipe.values.entries.joinToString("　") { (k, v) -> Knob.valueOf(k).label + " " + v }
        AlertDialog.Builder(activity).setTitle("保存到播放器？")
            .setMessage("基础风格　${recipe.style}\n总强度　${recipe.amount}%\n$summary\n\n" +
                "将开启美颜并替换播放器当前配方（包括自定参数）。已打开的视频和悬浮窗保持原样。")
            .setNegativeButton("取消", null)
            .setPositiveButton("保存并打开播放器") { _, _ ->
                looks.saveLook(name, controls, MakeupLevels(looks.all))
                player()
            }.show()
    }

    private fun promptStream(url: String?) {
        val field = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            hint = "https://"
            setText(url.orEmpty())
        }
        val dialog = AlertDialog.Builder(activity).setTitle("播放 HTTPS 视频")
            .setView(field).setNegativeButton("取消", null).setPositiveButton("播放", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val address = field.text.toString().trim()
            if (validPluginStream(address)) {
                dialog.dismiss()
                player(Uri.parse(address))
            } else field.error = "请输入有效的 HTTPS 视频直链"
        }
    }

    private companion object { const val PICK = 701 }
}
