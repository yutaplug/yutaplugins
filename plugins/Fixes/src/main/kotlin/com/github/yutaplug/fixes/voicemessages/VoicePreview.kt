package com.github.yutaplug.fixes.voicemessages

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.aliucord.Utils
import com.github.yutaplug.fixes.ThemeUi
import java.io.FileInputStream

/**
 * A finished voice message to listen to before it's sent: a play button and its waveform, which fills as it plays and
 * can be tapped or dragged to skip. [onTime] gets the time to show, whenever it changes. The player is only made once
 * Play is tapped, and let go when this leaves the screen.
 */
@SuppressLint("ViewConstructor")
internal class VoicePreview(context: Context, private val clip: VoiceClip, private val onTime: (String) -> Unit) :
    LinearLayout(context) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val length = Math.max(1, (clip.seconds * 1000).toInt())

    private var player: MediaPlayer? = null
    private var prepared = false
    private var playing = false
    private var position = 0
    private var shownTime = ""

    private val playIcon = Utils.getResId("exo_icon_play", "drawable")
    private val pauseIcon = Utils.getResId("exo_icon_pause", "drawable")
    private val icon = ImageView(context).apply {
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        setImageResource(playIcon)
    }
    private val button = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(VoiceSheet.brand(context))
        }
        contentDescription = "Play"
        val size = ThemeUi.dp(context, 24)
        addView(icon, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        setOnClickListener { if (playing) pause() else play() }
    }
    private val waveform = Waveform(context)

    /** Another app's sound (a call, music) takes over: stop talking over it. */
    private val focus = AudioManager.OnAudioFocusChangeListener { change -> if (change < 0) pause() }

    private val tick = object : Runnable {
        override fun run() {
            val active = player ?: return
            if (!playing || !prepared) return
            position = Math.min(length, active.currentPosition)
            show()
            main.postDelayed(this, 50L)
        }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val size = ThemeUi.dp(context, 40)
        addView(button, LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, 12) })
        addView(waveform, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        show()
    }

    private fun play() {
        playing = true
        showButton()
        @Suppress("DEPRECATION")
        audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        if (player != null) {
            if (prepared) begin()
            return
        }
        val fresh = MediaPlayer()
        player = fresh
        try {
            fresh.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            fresh.setOnPreparedListener {
                prepared = true
                if (playing) begin()
            }
            fresh.setOnCompletionListener {
                position = 0
                pause()
            }
            fresh.setOnErrorListener { _, _, _ ->
                failed()
                true
            }
            // The player keeps its own copy of the open file.
            FileInputStream(clip.file).use { fresh.setDataSource(it.fd) }
            fresh.prepareAsync()
        } catch (_: Exception) {
            failed()
        }
    }

    private fun begin() {
        val active = player ?: return
        if (Math.abs(active.currentPosition - position) > 100) active.seekTo(position)
        active.start()
        main.removeCallbacks(tick)
        main.postDelayed(tick, 50L)
    }

    fun pause() {
        if (!playing) return
        playing = false
        main.removeCallbacks(tick)
        if (prepared) player?.let { if (it.isPlaying) it.pause() }
        dropFocus()
        showButton()
        show()
    }

    private fun failed() {
        release()
        Utils.showToast("Couldn't play the voice message. You can still send it.")
    }

    private fun release() {
        main.removeCallbacks(tick)
        player?.release()
        player = null
        prepared = false
        playing = false
        dropFocus()
        showButton()
    }

    private fun dropFocus() {
        @Suppress("DEPRECATION")
        audio.abandonAudioFocus(focus)
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    private fun showButton() {
        icon.setImageResource(if (playing) pauseIcon else playIcon)
        button.contentDescription = if (playing) "Pause" else "Play"
    }

    private fun show() {
        waveform.played = position.toFloat() / length
        val total = VoiceSheet.clock(clip.seconds)
        val time = if (position == 0 && !playing) total else "${VoiceSheet.clock(position / 1000.0)} / $total"
        if (time == shownTime) return
        shownTime = time
        onTime(time)
    }

    /** The message's loudness as bars, the part already played in the brand color. */
    private inner class Waveform(context: Context) : View(context) {
        private val levels = FloatArray(Math.min(48, clip.waveform.size))
        private val done = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = VoiceSheet.brand(context) }
        private val left = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ThemeUi.color(context, "colorInteractiveNormal", 0xFFB9BBBE.toInt())
            alpha = 120
        }
        private val bar = RectF()
        private var dragging = false

        var played = 0f
            set(value) {
                if (dragging || field == value) return
                field = value
                invalidate()
            }

        init {
            val points = clip.waveform
            var i = 0
            while (i < levels.size) {
                val from = i * points.size / levels.size
                val to = Math.max(from + 1, (i + 1) * points.size / levels.size)
                var loudest = 0
                var j = from
                while (j < to) loudest = Math.max(loudest, points[j++].toInt() and 0xFF)
                levels[i++] = loudest / 255f
            }
        }

        override fun onDraw(canvas: Canvas) {
            VoiceSheet.drawBars(canvas, this, levels, left, bar)
            if (played <= 0f) return
            canvas.save()
            canvas.clipRect(0f, 0f, width * played, height.toFloat())
            VoiceSheet.drawBars(canvas, this, levels, done, bar)
            canvas.restore()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (width == 0) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    // Keep the gesture: the sheet would take it to drag itself closed.
                    parent?.requestDisallowInterceptTouchEvent(true)
                    dragging = false
                    played = Math.max(0f, Math.min(1f, event.x / width))
                    dragging = true
                }
                MotionEvent.ACTION_UP -> {
                    dragging = false
                    skipTo(played)
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    show()
                }
            }
            return true
        }
    }

    private fun skipTo(part: Float) {
        // Just short of the end, so the player still has something to play.
        position = Math.min(Math.max(0, length - 50), (part * length).toInt())
        if (prepared) player?.seekTo(position)
        show()
    }
}
