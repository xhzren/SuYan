package cn.lumina.speech

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.widget.*
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import java.util.Locale
import kotlin.math.roundToInt

/** Owned by the transcription page only. The ASR decoder never controls the playback clock. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class MediaPreview(
    context: Context, private val cues: List<Cue>, private val onActive: (Int) -> Unit
) : LinearLayout(context), Player.Listener {
    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private fun label(value: String, size: Int = 14) = TextView(context).apply {
        text = value
        textSize = size.toFloat()
        gravity = Gravity.CENTER
        setTextColor(0xfff8f6ff.toInt())
    }

    private val player = ExoPlayer.Builder(context).build()
    private val video = TextureView(context)
    private val hint = label("正在载入预览…")
    private val screen = FrameLayout(context)
    private val caption = label("", 17).apply {
        setBackgroundColor(0xb8000000.toInt())
        setPadding(dp(8), dp(3), dp(8), dp(3))
        setShadowLayer(3f, 0f, 1f, 0xff000000.toInt())
        typeface = Typeface.DEFAULT_BOLD
        visibility = View.GONE
    }
    private val play = label("播放")
    private val clock = label("00:00 / 00:00", 12)
    private val seek = SeekBar(context).apply { max = 100000; contentDescription = "预览进度" }
    private val follow = CheckBox(context).apply {
        text = "等字幕"
        textSize = 12f
        setTextColor(0xffd4beff.toInt())
        isChecked = true
    }
    private val notice = label("等待字幕生成，取消勾选可先看原片", 12).apply {
        setBackgroundColor(0xb8000000.toInt())
        visibility = View.GONE
    }
    private var ratio = 0f
    private var requested = false
    private var dragging = false
    private var pending = 0L
    private var active = -1
    private var generating = false
    private var disposed = false
    private var failed = false
    private val tick = Runnable { refresh() }

    init {
        orientation = VERTICAL
        setBackgroundColor(0xff181621.toInt())
        screen.apply {
            setBackgroundColor(0xff000000.toInt())
            addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            addView(hint, -1, -1)
            addView(caption, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                setMargins(dp(8), 0, dp(8), dp(10))
            })
            addView(notice, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
        }
        addView(screen, LayoutParams(-1, 0, 1f))
        val controls = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(play, dp(52), -1)
            addView(seek, LayoutParams(0, -1, 1f))
            addView(clock, -2, -1)
            addView(follow, -2, -1)
        }
        addView(controls, -1, dp(46))
        play.setTextColor(0xffccb0ff.toInt())
        play.setOnClickListener {
            if (!requested && player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            requested = !requested
            refresh()
        }
        follow.setOnCheckedChangeListener { _, _ -> refresh() }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                pending = player.currentPosition
                dragging = true
                refresh()
            }
            override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                if (!user || player.duration <= 0) return
                pending = player.duration * value / bar.max
                player.seekTo(pending)
                refresh()
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                refresh()
            }
        })
        player.setVideoTextureView(video)
        player.setAudioAttributes(AudioAttributes.DEFAULT, true)
        player.setHandleAudioBecomingNoisy(true)
        player.addListener(this)
    }

    fun open(uri: Uri) {
        stopPlayback()
        failed = false
        ratio = 0f
        positionCaption(0)
        active = -1
        caption.visibility = View.GONE
        hint.text = "正在载入预览…"
        hint.visibility = View.VISIBLE
        generating = true
        follow.visibility = View.VISIBLE
        visibility = View.VISIBLE
        player.setMediaItem(MediaItem.fromUri(uri))
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).build()
        player.prepare()
        refresh()
    }

    private fun fit() {
        if (ratio <= 0f || screen.width <= 0 || screen.height <= 0) return
        val w = minOf(screen.width, (screen.height * ratio).roundToInt()).coerceAtLeast(1)
        val h = minOf(screen.height, (screen.width / ratio).roundToInt()).coerceAtLeast(1)
        if (video.layoutParams.width != w || video.layoutParams.height != h) {
            video.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }
        positionCaption((screen.height - h) / 2)
    }

    private fun positionCaption(letterbox: Int) {
        val params = caption.layoutParams as FrameLayout.LayoutParams
        if (params.bottomMargin != letterbox + dp(10)) {
            params.bottomMargin = letterbox + dp(10)
            caption.layoutParams = params
        }
    }

    override fun onTracksChanged(tracks: Tracks) {
        // Match AudioTrackReader's first audio track even when a later track
        // carries the container's default flag or matches the phone language.
        val first = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO } ?: return
        if (first.isTrackSupported(0) && !first.isTrackSelected(0)) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(first.mediaTrackGroup, 0)).build()
        }
    }

    override fun onVideoSizeChanged(size: VideoSize) {
        if (size.height > 0 && size.width > 0) {
            ratio = size.width * size.pixelWidthHeightRatio / size.height
            fit()
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        // An intentional pause for scrubbing or waiting must preserve play intent.
        if (!playWhenReady && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
            requested = false
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (disposed) return
        if (player.playbackState == Player.STATE_ENDED) requested = false
        if (player.playbackState == Player.STATE_READY) {
            hint.text = if (player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) "" else "音频预览"
            hint.visibility = if (hint.text.isEmpty()) View.GONE else View.VISIBLE
        }
        refresh()
    }

    override fun onPlayerError(error: PlaybackException) {
        failed = true
        requested = false
        hint.text = "无法预览此文件，仍可尝试转写"
        hint.visibility = View.VISIBLE
        refresh()
    }

    fun seekToCue(index: Int) {
        if (failed || index !in cues.indices) return
        player.seekTo(cues[index].startMs)
        requested = true
        refresh()
    }

    fun completed() {
        generating = false
        follow.visibility = View.GONE
        refresh()
    }

    private fun time(ms: Long): String {
        val t = ms / 1000
        return if (t < 3600) String.format(Locale.ROOT, "%02d:%02d", t / 60, t % 60)
        else String.format(Locale.ROOT, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60)
    }

    fun refresh() {
        if (disposed) return
        removeCallbacks(tick)
        val pos = if (dragging) pending else player.currentPosition.coerceAtLeast(0)
        val duration = player.duration.coerceAtLeast(0)
        val waiting = requested && cues.waitingForCue(pos, generating, follow.isChecked)
        notice.visibility = if (waiting) View.VISIBLE else View.GONE
        val shouldPlay = requested && !dragging && !waiting && !failed
        if (player.playWhenReady != shouldPlay) player.playWhenReady = shouldPlay
        val i = cues.activeCue(pos)
        if (i != active) {
            active = i
            caption.text = cues.getOrNull(i)?.text.orEmpty()
            caption.visibility = if (i == -1) View.GONE else View.VISIBLE
            onActive(i)
        }
        play.isEnabled = !failed
        play.text = if (requested) "暂停" else "播放"
        seek.isEnabled = duration > 0 && !failed
        if (!dragging) seek.progress = if (duration > 0) (pos * seek.max / duration).toInt() else 0
        val shown = time(pos) + " / " + time(duration)
        if (clock.text != shown) clock.text = shown
        if (shouldPlay) postDelayed(tick, 60L)
    }

    fun stopPlayback() {
        requested = false
        dragging = false
        removeCallbacks(tick)
        player.pause()
        refresh()
    }

    fun dispose() {
        disposed = true
        removeCallbacks(tick)
        player.removeListener(this)
        player.clearVideoTextureView(video)
        player.release()
    }
}
