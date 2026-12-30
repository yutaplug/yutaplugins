package com.github.yutaplug.fixes.videozoom

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.media.WidgetMedia
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi

/**
 * Zooming into videos in Discord's media viewer, like images: pinch to zoom (up to 5x), drag to move around while
 * zoomed, double-tap to zoom in or back out, or the zoom in and out buttons in the video's controls. Discord plays
 * videos there on a TextureView, so the video's frame is simply scaled and moved; a single tap still shows or hides
 * the controls.
 */
internal class VideoZoomFix :
    Fix(
        "VideoZoom",
        "Zoom into videos",
        "Pinch to zoom into videos in the media viewer, drag to move around, double-tap to zoom in or out, or use " +
            "the zoom buttons in the video's controls.",
    ) {
    private val buttonsHidden = FixOption(
        "videoZoomHideButtons",
        "Hide the zoom buttons",
        "No zoom in and out buttons in the video's controls. Pinching and double-tapping still zoom.",
        false,
    )

    override val fixOptions get() = listOf(buttonsHidden)

    // Read each time a video opens.
    override fun onOptionChanged(option: FixOption) {}

    override fun start(context: Context) {
        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    install(call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't make the video zoomable", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    @SuppressLint("ClickableViewAccessibility")
    private fun install(root: View) {
        val player = root.findViewById<View>(Utils.getResId("media_player_view", "id")) ?: return
        // ExoPlayer's frame around the video surface: scaling it keeps the video's aspect ratio and centering.
        val frame = player.findViewById<View>(Utils.getResId("exo_content_frame", "id")) ?: return
        val surface = (player as? com.google.android.exoplayer2.ui.PlayerView)?.videoSurfaceView ?: return
        val zoom = Zoom(frame, surface)
        val scaler = ScaleGestureDetector(root.context, zoom)
        val gestures = GestureDetector(root.context, zoom)
        val toFrame = Matrix()
        surface.setOnTouchListener { _, event ->
            // The surface is inside the frame being scaled and moved, so its own touch positions shrink and move with
            // the zoom: a pinch or drag seemed to do almost nothing, and pinching out didn't zoom back out. The
            // detectors get the touch in the frame's unzoomed box instead, which stays put on screen.
            toFrame.setTranslate(surface.left.toFloat(), surface.top.toFloat())
            toFrame.postConcat(frame.matrix)
            val steady = MotionEvent.obtain(event)
            steady.transform(toFrame)
            try {
                scaler.onTouchEvent(steady)
                gestures.onTouchEvent(steady)
            } finally {
                steady.recycle()
            }
            // While zoomed (or zooming) the touch is ours; otherwise Discord's tap still shows the controls.
            zoom.scale > 1.01f || scaler.isInProgress || event.pointerCount > 1
        }
        if (!isOptionOn(buttonsHidden)) addButtons(root, zoom)
    }

    /** Zoom in and out buttons at the end of the video's controls bar, after its duration, shown with the controls. */
    private fun addButtons(root: View, zoom: Zoom) {
        val controls = root.findViewById<View>(Utils.getResId("media_player_control_view", "id")) ?: return
        val duration = controls.findViewById<View>(Utils.getResId("exo_duration", "id")) ?: return
        val bar = duration.parent as? LinearLayout ?: return
        if (bar.findViewWithTag<View>(BUTTON_TAG) != null) return
        val context = root.context
        val zoomOut = button(context, "ic_video_zoom_out_24dp", "Zoom out") { zoom.step(1f / STEP) } ?: return
        val zoomIn = button(context, "ic_video_zoom_in_24dp", "Zoom in") { zoom.step(STEP) } ?: return
        bar.addView(zoomOut)
        bar.addView(zoomIn)
        val refresh = {
            zoomOut.isEnabled = zoom.scale > 1.01f
            zoomOut.alpha = if (zoomOut.isEnabled) 1f else 0.4f
            zoomIn.isEnabled = zoom.scale < Zoom.MAX - 0.01f
            zoomIn.alpha = if (zoomIn.isEnabled) 1f else 0.4f
        }
        zoom.onChanged = refresh
        refresh()
    }

    /** A button like the controls' play button: 24dp, white icon, the ripple of ExoPlayer's media buttons. */
    private fun button(context: Context, icon: String, label: String, onClick: () -> Unit): ImageButton? {
        val own = resources ?: return null
        val id = own.getIdentifier(icon, "drawable", "com.github.yutaplug.fixes")
        if (id == 0) return null
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
        return ImageButton(context).apply {
            tag = BUTTON_TAG
            setImageDrawable(ResourcesCompat.getDrawable(own, id, null))
            if (ripple.resourceId != 0) setBackgroundResource(ripple.resourceId) else background = null
            setPadding(0, 0, 0, 0)
            contentDescription = label
            val size = ThemeUi.dp(context, 24)
            layoutParams = LinearLayout.LayoutParams(size, size).apply { marginStart = ThemeUi.dp(context, 16) }
            setOnClickListener { onClick() }
        }
    }

    /** The frame's zoom and position, kept so the video always covers the screen where it can. */
    private class Zoom(private val frame: View, private val surface: View) :
        GestureDetector.SimpleOnGestureListener(),
        ScaleGestureDetector.OnScaleGestureListener {
        var scale = 1f
            private set

        /** Called after every change, to update the zoom buttons. */
        var onChanged: (() -> Unit)? = null

        /** While zoomed the touches are taken from Discord's tap handling, so a plain tap is passed on to it here. */
        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (scale > 1.01f) surface.performClick()
            return true
        }

        override fun onScaleBegin(detector: ScaleGestureDetector) = true

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomAround(scale * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {}

        override fun onScroll(down: MotionEvent?, move: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scale <= 1.01f) return false
            apply(scale, frame.translationX - dx, frame.translationY - dy)
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            if (scale > 1.01f) {
                apply(1f, 0f, 0f)
            } else {
                zoomAround(DOUBLE_TAP, event.x, event.y)
            }
            return true
        }

        /** Zooms by [factor] around the middle of the screen (the zoom buttons). */
        fun step(factor: Float) {
            val next = scale * factor
            // Zooming out the last bit snaps back to the whole video.
            if (next < 1.05f) apply(1f, 0f, 0f) else zoomAround(next, frame.width / 2f, frame.height / 2f)
        }

        /** Zooms to [target] keeping the point at ([x], [y]) of the unzoomed frame where it is on screen. */
        private fun zoomAround(target: Float, x: Float, y: Float) {
            val next = Math.max(1f, Math.min(MAX, target))
            val focusX = x - frame.width / 2f
            val focusY = y - frame.height / 2f
            val ratio = next / scale
            apply(next, frame.translationX * ratio + focusX * (1 - ratio), frame.translationY * ratio + focusY * (1 - ratio))
        }

        private fun apply(next: Float, x: Float, y: Float) {
            scale = next
            // The frame can move as far as its zoomed edges reach the screen's edges, no further.
            val limitX = frame.width * (next - 1) / 2f
            val limitY = frame.height * (next - 1) / 2f
            frame.scaleX = next
            frame.scaleY = next
            frame.translationX = Math.max(-limitX, Math.min(limitX, x))
            frame.translationY = Math.max(-limitY, Math.min(limitY, y))
            onChanged?.invoke()
        }

        companion object {
            const val MAX = 5f
            const val DOUBLE_TAP = 2.5f
        }
    }

    private companion object {
        const val BUTTON_TAG = "FixesVideoZoomButton"
        const val STEP = 1.5f
    }
}
