package com.github.yutaplug.fixes.mediagroups

import android.app.Activity
import android.graphics.Rect
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import com.aliucord.Utils
import com.github.yutaplug.fixes.ThemeUi

/**
 * Dragging the media up or down in Discord's media screen: it follows the finger, and let go far or fast enough it
 * slides off and the screen closes, otherwise it slides back. Not while zoomed in, where a drag moves the picture.
 */
internal class CloseDrag(private val activity: Activity, private val container: View) {
    private enum class State { IGNORED, WAITING, DRAGGING, LET_GO }

    private val slop = ViewConfiguration.get(activity).scaledTouchSlop * 1.5f
    private val flingSpeed = ThemeUi.dp(activity, 800).toFloat()
    private val media = listOf("media_player_view", "media_image", "media_loading_indicator")
        .mapNotNull { container.findViewById<View>(Utils.getResId(it, "id")) }

    /** What keeps its own drags: the bar on top, the video's controls (its seek bar) and the group's thumbnails. */
    private val controls = listOfNotNull<View>(
        container.findViewById(Utils.getResId("action_bar_toolbar_layout", "id")),
        container.findViewById(Utils.getResId("media_player_control_view", "id")),
        container.findViewWithTag(MediaViewer.STRIP_TAG),
    )

    private var state = State.IGNORED
    private var closing = false
    private var downX = 0f
    private var downY = 0f
    private var startY = 0f
    private var speed: VelocityTracker? = null

    /** Whether the drag just began with the event given to [handle]: whoever had the touch until then must let go. */
    var justBegan = false
        private set

    /** Takes a touch of the screen's. True when it's part of a drag, so nothing else should get it. */
    fun handle(event: MotionEvent): Boolean {
        justBegan = false
        if (closing) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                state = if (isOnControls(event)) State.IGNORED else State.WAITING
                speed?.recycle()
                speed = if (state == State.WAITING) VelocityTracker.obtain() else null
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (state == State.WAITING) state = State.IGNORED
                if (state == State.DRAGGING) slideBack()
            }
        }
        speed?.addMovement(event)
        if (event.actionMasked == MotionEvent.ACTION_MOVE) {
            if (state == State.WAITING) decide(event)
            if (state == State.DRAGGING) moveTo(event.y - startY)
        }
        val taken = state == State.DRAGGING || state == State.LET_GO
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (state == State.DRAGGING) {
                if (event.actionMasked == MotionEvent.ACTION_UP) letGo(event.y - startY) else slideBack()
            }
            state = State.IGNORED
            speed?.recycle()
            speed = null
        }
        return taken
    }

    /** The first real movement tells whether it's an up or down drag. */
    private fun decide(event: MotionEvent) {
        val dx = Math.abs(event.x - downX)
        val dy = Math.abs(event.y - downY)
        if (dx < slop && dy < slop) return
        if (dy <= dx || MediaViewer.isZoomed(container)) {
            state = State.IGNORED
            return
        }
        state = State.DRAGGING
        justBegan = true
        startY = event.y
    }

    private fun letGo(offset: Float) {
        val tracker = speed
        tracker?.computeCurrentVelocity(1000)
        val velocity = tracker?.yVelocity ?: 0f
        val flung = Math.abs(velocity) > flingSpeed
        // Flicked back the other way, it stays.
        val goesOn = velocity * offset > 0
        if (if (flung) goesOn else Math.abs(offset) > container.height * 0.2f) slideOff(offset > 0) else slideBack()
    }

    private fun moveTo(offset: Float) {
        for (view in media) {
            view.animate().cancel()
            view.translationY = offset
        }
    }

    private fun slideBack() {
        state = State.LET_GO
        for (view in media) view.animate().translationY(0f).setDuration(SLIDE_MS).start()
    }

    private fun slideOff(down: Boolean) {
        closing = true
        val target = if (down) container.height.toFloat() else -container.height.toFloat()
        for (view in media) view.animate().translationY(target).setDuration(SLIDE_MS).start()
        // Not at an animation's end: a hidden view's may never come.
        container.postDelayed({
            if (!activity.isFinishing) {
                activity.finish()
                activity.overridePendingTransition(0, android.R.anim.fade_out)
            }
        }, SLIDE_MS)
    }

    private fun isOnControls(event: MotionEvent): Boolean {
        val place = Rect()
        val spot = IntArray(2)
        // On screen, as both the touch and the views can be given in it, whatever the window's insets are.
        for (view in controls) {
            if (!view.isShown) continue
            view.getLocationOnScreen(spot)
            place.set(spot[0], spot[1], spot[0] + view.width, spot[1] + view.height)
            if (place.contains(event.rawX.toInt(), event.rawY.toInt())) return true
        }
        return false
    }

    private companion object {
        const val SLIDE_MS = 180L
    }
}
