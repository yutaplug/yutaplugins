package com.github.yutaplug.fixes.videozoom

import android.annotation.SuppressLint
import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.media.WidgetMedia
import com.github.yutaplug.fixes.Fix

/**
 * Zooming into videos in Discord's media viewer, like images: pinch to zoom (up to 5x), drag to move around while
 * zoomed, double-tap to zoom in or back out. Discord plays videos there on a TextureView, so the video's frame is
 * simply scaled and moved; a single tap still shows or hides the controls.
 */
internal class VideoZoomFix :
    Fix(
        "VideoZoom",
        "Zoom into videos",
        "Pinch to zoom into videos in the media viewer, drag to move around, and double-tap to zoom in or out.",
    ) {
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
        surface.setOnTouchListener { _, event ->
            scaler.onTouchEvent(event)
            gestures.onTouchEvent(event)
            // While zoomed (or zooming) the touch is ours; otherwise Discord's tap still shows the controls.
            zoom.scale > 1.01f || scaler.isInProgress || event.pointerCount > 1
        }
    }

    /** The frame's zoom and position, kept so the video always covers the screen where it can. */
    private class Zoom(private val frame: View, private val surface: View) :
        GestureDetector.SimpleOnGestureListener(),
        ScaleGestureDetector.OnScaleGestureListener {
        var scale = 1f
            private set

        /** While zoomed the touches are taken from Discord's tap handling, so a plain tap is passed on to it here. */
        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (scale > 1.01f) surface.performClick()
            return true
        }

        override fun onScaleBegin(detector: ScaleGestureDetector) = true

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val next = Math.max(1f, Math.min(MAX, scale * detector.scaleFactor))
            // Zooms toward the fingers: the point under them stays put.
            val focusX = detector.focusX - frame.width / 2f
            val focusY = detector.focusY - frame.height / 2f
            val ratio = next / scale
            apply(next, frame.translationX * ratio + focusX * (1 - ratio), frame.translationY * ratio + focusY * (1 - ratio))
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
                val next = DOUBLE_TAP
                apply(next, (frame.width / 2f - event.x) * (next - 1), (frame.height / 2f - event.y) * (next - 1))
            }
            return true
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
        }

        private companion object {
            const val MAX = 5f
            const val DOUBLE_TAP = 2.5f
        }
    }
}
