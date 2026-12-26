package com.github.yutaplug.fixes.modernlayout

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import com.github.yutaplug.fixes.ThemeUi

/**
 * Tells [onSwipe] of a swipe to either side that starts on it. What's in it keeps its taps and holds until the finger
 * clearly moves sideways, and has to take touches everywhere, or the swipe is lost. It follows the finger a little.
 */
@SuppressLint("ViewConstructor")
internal class SwipeFrame(context: Context, private val onSwipe: () -> Unit) : FrameLayout(context) {
    var swipes = false

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val enough = ThemeUi.dp(context, 40)
    private val reach = ThemeUi.dp(context, 20).toFloat()
    private var startX = 0f
    private var startY = 0f
    private var swiping = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Not from the view's own coordinates, which move along with it.
                startX = event.rawX
                startY = event.rawY
                swiping = false
            }
            MotionEvent.ACTION_MOVE -> {
                val x = Math.abs(event.rawX - startX)
                if (swipes && !swiping && x > slop && x > 1.5f * Math.abs(event.rawY - startY)) {
                    swiping = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
        }
        return swiping
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!swiping) return super.onTouchEvent(event)
        val x = event.rawX - startX
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> translationX = Math.max(-reach, Math.min(x / 4, reach))
            MotionEvent.ACTION_UP -> {
                settle()
                if (Math.abs(x) >= enough) onSwipe()
            }
            MotionEvent.ACTION_CANCEL -> settle()
        }
        return true
    }

    private fun settle() {
        swiping = false
        animate().translationX(0f).setDuration(150L).start()
    }
}
