package com.github.yutaplug.fixes.voice

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.content.ContextCompat
import co.discord.media_engine.VideoStreamRenderer
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import org.webrtc.RendererCommon

/**
 * [FloatingCamera]'s window: one video in Discord's own renderer, in the video's shape, with an X. A drag moves it, a
 * tap runs [open]. It's made with the app's context, so it can go from one screen to the next. [release] must be called
 * when it's done, or the stream keeps drawing into it.
 */
internal class FloatingVideo(
    private val context: Context,
    private val open: () -> Unit,
    private val close: () -> Unit,
) : RendererCommon.RendererEvents {
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val video = VideoStreamRenderer(context)
    private val box = FrameLayout(context)
    private var playing: Int? = null

    /** The screen it's in, or null while it's a window of its own ([overlay]). */
    private var host: ViewGroup? = null
    private var overlay: WindowManager.LayoutParams? = null

    private var width = 0
    private var height = 0

    init {
        box.setBackgroundColor(Color.BLACK)
        // Over the screen it's in, but under the X.
        video.setZOrderMediaOverlay(true)
        box.addView(video, FrameLayout.LayoutParams(-1, -1))
        val corner = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.END)
        corner.setMargins(dp(4), dp(4), dp(4), dp(4))
        box.addView(closeButton(), corner)
        box.setOnTouchListener(Drag())
        shape(16, 9)
    }

    // region where it is

    /** Puts it in [screen], or over every app when that's null. */
    fun place(screen: Activity?) {
        if (screen == null) {
            if (overlay != null) return
            remove()
            @Suppress("DEPRECATION")
            val type = if (Build.VERSION.SDK_INT >= 26) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            val params = WindowManager.LayoutParams(width, height, type, flags, PixelFormat.TRANSLUCENT)
            params.gravity = Gravity.TOP or Gravity.LEFT
            windows.addView(box, params)
            overlay = params
        } else {
            val content = screen.findViewById<ViewGroup>(android.R.id.content) ?: return
            if (host === content) return
            remove()
            content.addView(box, FrameLayout.LayoutParams(width, height, Gravity.TOP or Gravity.LEFT))
            host = content
        }
        moveTo(spotX, spotY)
    }

    /** [screen] is closing: don't keep it alive. */
    fun leave(screen: Activity) {
        if (host != null && host === screen.findViewById<ViewGroup>(android.R.id.content)) remove()
    }

    private fun remove() {
        if (overlay != null) windows.removeViewImmediate(box)
        overlay = null
        host?.removeView(box)
        host = null
    }

    /** Moves it there, kept on the screen, and remembers that for the next time. Null is its first place. */
    private fun moveTo(x: Int?, y: Int?) {
        val metrics = context.resources.displayMetrics
        val areaWidth = host?.width?.takeIf { it > 0 } ?: metrics.widthPixels
        val areaHeight = host?.height?.takeIf { it > 0 } ?: metrics.heightPixels
        val left = Math.max(0, Math.min(areaWidth - width, x ?: (areaWidth - width - dp(12))))
        val top = Math.max(0, Math.min(areaHeight - height, y ?: dp(96)))
        if (x != null) {
            spotX = left
            spotY = top
        }
        val window = overlay
        if (window != null) {
            window.x = left
            window.y = top
            window.width = width
            window.height = height
            windows.updateViewLayout(box, window)
            return
        }
        // Margins, not a translation: before Android 7 a video doesn't follow its view's translation.
        val params = box.layoutParams as? FrameLayout.LayoutParams ?: return
        params.leftMargin = left
        params.topMargin = top
        params.width = width
        params.height = height
        box.layoutParams = params
    }

    /** The size for a video of this shape: always about the same area, however wide or tall. */
    private fun shape(videoWidth: Int, videoHeight: Int) {
        if (videoWidth <= 0 || videoHeight <= 0) return
        val ratio = Math.max(0.4, Math.min(2.5, videoWidth / videoHeight.toDouble()))
        width = (dp(SIDE) * Math.sqrt(ratio)).toInt()
        height = (dp(SIDE) / Math.sqrt(ratio)).toInt()
    }

    private inner class Drag : View.OnTouchListener {
        private var fingerX = 0f
        private var fingerY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val dx = event.rawX - fingerX
            val dy = event.rawY - fingerY
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val window = overlay
                    val params = box.layoutParams as? FrameLayout.LayoutParams
                    fingerX = event.rawX
                    fingerY = event.rawY
                    startX = window?.x ?: params?.leftMargin ?: 0
                    startY = window?.y ?: params?.topMargin ?: 0
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && Math.hypot(dx.toDouble(), dy.toDouble()) > dp(8)) dragging = true
                    if (dragging) moveTo(startX + dx.toInt(), startY + dy.toInt())
                }
                MotionEvent.ACTION_UP -> if (!dragging) open()
            }
            return true
        }
    }

    // endregion

    // region the video

    fun play(stream: Int) {
        if (playing == stream) return
        val engine = StoreStream.getMediaEngine().voiceEngineNative ?: throw IllegalStateException("No voice engine")
        playing = stream
        video.attachToStream(engine, stream.toString(), this)
    }

    fun release() {
        playing = null
        video.attachToStream(StoreStream.getMediaEngine().voiceEngineNative, null, null)
        remove()
    }

    override fun onFirstFrameRendered() {}

    /** Comes from the thread that draws the video. */
    override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {
        Utils.mainThread.post {
            if (playing != null) {
                if (rotation % 180 == 0) shape(videoWidth, videoHeight) else shape(videoHeight, videoWidth)
                if (overlay != null || host != null) moveTo(spotX, spotY)
            }
        }
    }

    // endregion

    private fun closeButton() = ImageView(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x99000000.toInt())
        }
        setImageDrawable(ContextCompat.getDrawable(context, Utils.getResId("ic_close_white_24dp", "drawable")))
        setPadding(dp(5), dp(5), dp(5), dp(5))
        contentDescription = "Close"
        setOnClickListener { close() }
    }

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    private companion object {
        /** The side of the window if its video were square, in dp. */
        const val SIDE = 170

        /** Where it was last dragged to, until the app closes. */
        var spotX: Int? = null
        var spotY: Int? = null
    }
}
