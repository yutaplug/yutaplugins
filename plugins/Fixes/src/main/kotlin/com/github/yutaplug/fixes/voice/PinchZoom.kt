package com.github.yutaplug.fixes.voice

import android.os.Build
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.views.calls.VideoCallParticipantView
import com.discord.widgets.voice.fullscreen.WidgetCallFullscreen
import com.github.yutaplug.fixes.FixPatcher
import org.webrtc.SurfaceViewRenderer
import java.lang.ref.WeakReference

/**
 * Part of [VoiceFix]: pinching to zoom into the camera or screen share that fills the call screen. Dragging moves
 * around while zoomed, and a double-tap goes back.
 *
 * Discord's grid of people is a list, and a list lets others look at its touches first. So taps, long presses and
 * everything else in the call work as before, and only a zoom's own touches are kept from them. The picture is a
 * SurfaceView, which Android moves and scales along with its screen from version 7 on; before that there's no zoom.
 */
internal class PinchZoom(private val patcher: FixPatcher) {
    private var running = false

    /** The open call screen's zoom. */
    private var current: WeakReference<Touches>? = null

    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        running = true
        patcher.patch(
            WidgetCallFullscreen::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val id = Utils.getResId("call_video_recycler", "id")
                val grid = (call.args[0] as View).findViewById<View>(id) as? RecyclerView ?: return@Hook
                val touches = Touches(grid)
                grid.addOnItemTouchListener(touches)
                grid.addOnLayoutChangeListener(touches)
                current = WeakReference(touches)
            },
        )
        // Runs when a picture is laid out, and makes it be drawn at the size it has on screen again.
        patcher.patch(
            SurfaceViewRenderer::class.java.getDeclaredMethod("updateSurfaceSize"),
            PreHook { call -> if (current?.get()?.isSharp(call.thisObject) == true) call.result = null },
        )
    }

    /** Whether the open call screen is zoomed in, so drags move the picture. */
    fun isZoomed() = current?.get()?.isZoomed == true

    /** A call screen that's still open keeps the listeners, which then do nothing. */
    fun stop() {
        running = false
        current?.get()?.reset()
        current = null
    }

    private inner class Touches(private val grid: RecyclerView) :
        GestureDetector.SimpleOnGestureListener(),
        RecyclerView.OnItemTouchListener,
        ScaleGestureDetector.OnScaleGestureListener,
        View.OnLayoutChangeListener {
        private val pinches = ScaleGestureDetector(grid.context, this).apply { isQuickScaleEnabled = false }
        private val drags = GestureDetector(grid.context, this).apply { setIsLongpressEnabled(false) }
        private val rendererId = Utils.getResId("participant_video_stream_renderer", "id")

        /** This touch belongs to the zoom, so what's under it doesn't get it. */
        private var taken = false

        // What's zoomed: nothing, or the picture, the tile around it and whose picture it is.
        private var picture: SurfaceViewRenderer? = null
        private var tile: VideoCallParticipantView? = null
        private var person: String? = null
        private var zoom = 1f

        /** The size the picture is drawn at while that's more than it has on screen. */
        private var sharpWidth = 0
        private var sharpHeight = 0

        val isZoomed get() = picture != null

        fun isSharp(renderer: Any?) = sharpWidth != 0 && renderer === picture

        override fun onInterceptTouchEvent(list: RecyclerView, event: MotionEvent): Boolean {
            if (!running) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> taken = false
                MotionEvent.ACTION_POINTER_DOWN -> if (hold()) taken = true
            }
            follow(event)
            return taken
        }

        override fun onTouchEvent(list: RecyclerView, event: MotionEvent) {
            // A touch that's taken from its start comes here too, after it was already followed above.
            if (event.actionMasked != MotionEvent.ACTION_DOWN) follow(event)
        }

        override fun onRequestDisallowInterceptTouchEvent(disallow: Boolean) {}

        private fun follow(event: MotionEvent) {
            pinches.onTouchEvent(event)
            drags.onTouchEvent(event)
            val action = event.actionMasked
            val ended = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
            // Two fingers that didn't zoom, or zoomed all the way out.
            if (ended && picture != null && zoom < BARELY) reset()
        }

        /** Finds the picture to zoom: there's one when a single tile fills the screen and shows video. */
        private fun hold(): Boolean {
            if (picture != null) return true
            if (grid.adapter?.itemCount != 1) return false
            val only = grid.getChildAt(0) as? VideoCallParticipantView ?: return false
            val video = only.findViewById<View>(rendererId) as? SurfaceViewRenderer ?: return false
            if (!video.isShown || video.width == 0 || video.height == 0) return false
            picture = video
            tile = only
            person = only.l?.a
            return true
        }

        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            if (picture == null) return false
            sharpen()
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val video = picture ?: return false
            val box = tile ?: return false
            val next = Math.max(1f, Math.min(MOST, zoom * detector.scaleFactor))
            val x = across().zoom(zoom, next, video.translationX, detector.focusX - box.left)
            val y = down().zoom(zoom, next, video.translationY, detector.focusY - box.top)
            show(next, x, y)
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {}

        override fun onScroll(from: MotionEvent?, to: MotionEvent, dx: Float, dy: Float): Boolean {
            val video = picture ?: return false
            taken = true
            show(zoom, across().keep(video.translationX - dx, zoom), down().keep(video.translationY - dy, zoom))
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            if (picture == null) return false
            taken = true
            reset()
            return true
        }

        private fun across(): ZoomMath {
            val video = picture!!
            return ZoomMath(video.width.toFloat(), video.left + video.width / 2f, tile!!.width.toFloat())
        }

        private fun down(): ZoomMath {
            val video = picture!!
            return ZoomMath(video.height.toFloat(), video.top + video.height / 2f, tile!!.height.toFloat())
        }

        private fun show(next: Float, x: Float, y: Float) {
            val video = picture ?: return
            zoom = next
            video.scaleX = next
            video.scaleY = next
            video.translationX = x
            video.translationY = y
        }

        fun reset() {
            show(1f, 0f, 0f)
            val video = picture
            val wasSharp = sharpWidth != 0
            picture = null
            tile = null
            person = null
            sharpWidth = 0
            sharpHeight = 0
            if (wasSharp) video?.holder?.setSizeFromLayout()
        }

        /**
         * Discord draws the picture at the size it has on screen, so a 1080p screen share on an upright phone loses
         * most of its detail, and zooming would only enlarge what's left. While zoomed it's drawn at its own size.
         */
        private fun sharpen() {
            val video = picture ?: return
            val ratio = Math.min(SHARPEST, VIDEO_WIDTH.getInt(video) / video.width.toFloat())
            if (ratio < 1.1f) return
            val width = Math.round(video.width * ratio)
            val height = Math.round(video.height * ratio)
            if (width == sharpWidth && height == sharpHeight) return
            sharpWidth = width
            sharpHeight = height
            video.holder.setFixedSize(width, height)
        }

        /** The grid was laid out: people came or went, or the video changed its shape. */
        override fun onLayoutChange(
            view: View,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            oldLeft: Int,
            oldTop: Int,
            oldRight: Int,
            oldBottom: Int,
        ) {
            val video = picture ?: return
            val box = tile ?: return
            if (grid.adapter?.itemCount != 1 || grid.getChildAt(0) !== box || box.l?.a != person || !video.isShown) {
                reset()
            } else {
                show(zoom, across().keep(video.translationX, zoom), down().keep(video.translationY, zoom))
            }
        }
    }

    private companion object {
        /** The most a picture can be zoomed, like in the media viewer. */
        const val MOST = 5f

        /** Zoomed less than this is as good as not at all. */
        const val BARELY = 1.05f

        /** The most a picture is drawn larger than it is on screen. */
        const val SHARPEST = 3f

        /** The width of the video itself, the way up it's shown. */
        val VIDEO_WIDTH = SurfaceViewRenderer::class.java
            .getDeclaredField("rotatedFrameWidth")
            .apply { isAccessible = true }
    }
}
