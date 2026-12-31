package com.github.yutaplug.fixes.emojipanel

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.coordinatorlayout.widget.CoordinatorLayout
import com.google.android.material.appbar.AppBarLayout

/**
 * Around everything in the emoji panel, so that it can be dragged anywhere, like newer Discord's: pulled up it expands
 * first and then scrolls, and pulled down it scrolls to the top first and then gets smaller, or closes.
 *
 * It looks at each touch before the lists do, also once one of them scrolls: a list asks its parents to stay out of it
 * then, which only covers intercepting. That's how one drag can go from the list to the panel and back.
 */
@SuppressLint("ViewConstructor")
internal class PanelTouches(
    private val handle: PanelHandle,
    /** Or only the bar at the top drags the panel, and the lists just scroll. */
    private val anywhere: Boolean,
) : FrameLayout(handle.context) {
    private enum class Owner { CONTENT, PANEL, CONTENT_ONLY }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private var owner = Owner.CONTENT_ONLY
    private var startX = 0f
    private var startY = 0f

    /** Where the content last had the drag for itself: from there on, the panel could have it. */
    private var anchor = 0f

    /** Whether it's known that this isn't a tap or a drag to the side. */
    private var isVertical = false

    /** Whether there's room to expand, once this drag has asked. */
    private var canGrow: Boolean? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!anywhere) return super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                anchor = startY
                isVertical = false
                canGrow = null
                // The bar at the top does its own dragging.
                owner = if (event.y < handle.bottom) Owner.CONTENT_ONLY else Owner.CONTENT
                if (owner == Owner.CONTENT) handle.startTracking()
                super.dispatchTouchEvent(event)
                // Also when nothing in the panel wants it: it can still become a drag.
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (owner == Owner.CONTENT) leaveToContent()
            // The finger that dragged it is gone, and the other one is somewhere else.
            MotionEvent.ACTION_POINTER_UP -> if (owner == Owner.PANEL && event.actionIndex == 0) letGo()
            MotionEvent.ACTION_MOVE -> {
                // Closed meanwhile, like with the back button.
                if (owner == Owner.PANEL && !isShown) letGo()
                if (owner != Owner.CONTENT_ONLY) handle.track(event)
                if (owner == Owner.CONTENT && isForPanel(event)) {
                    take(event)
                } else if (owner == Owner.PANEL && handle.dragTo(event.rawY)) {
                    giveBack(event)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (owner == Owner.PANEL) {
                    letGo()
                    return true
                }
                if (owner == Owner.CONTENT) leaveToContent()
            }
        }
        if (owner != Owner.PANEL) super.dispatchTouchEvent(event)
        return true
    }

    private fun letGo() {
        owner = Owner.CONTENT_ONLY
        handle.release()
    }

    private fun leaveToContent() {
        owner = Owner.CONTENT_ONLY
        handle.stopTracking()
    }

    private fun isForPanel(event: MotionEvent): Boolean {
        if (!isVertical) {
            val x = Math.abs(event.rawX - startX)
            val y = Math.abs(event.rawY - startY)
            if (Math.max(x, y) < slop) return false
            // To the side, or a sheet opened over it from holding an emoji.
            if (x > y || !hasWindowFocus()) {
                leaveToContent()
                return false
            }
            isVertical = true
        }
        val moved = event.rawY - anchor
        val wanted = when {
            moved < 0 -> !handle.isExpanded && (canGrow ?: handle.canGrow().also { canGrow = it })
            moved > 0 -> !canScrollBack(event)
            else -> false
        }
        if (!wanted) {
            anchor = event.rawY
            return false
        }
        return Math.abs(moved) >= slop
    }

    private fun take(event: MotionEvent) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
        // Or a slanted drag would open the channel list.
        parent?.requestDisallowInterceptTouchEvent(true)
        owner = Owner.PANEL
        handle.grab(event.rawY)
    }

    /** The panel can't get any bigger, and the finger goes on: the list under it scrolls instead. */
    private fun giveBack(event: MotionEvent) {
        val list = listAt(event) ?: return
        if (!list.canScrollVertically(1)) return
        handle.settle()
        owner = Owner.CONTENT
        anchor = event.rawY
        // A touch that has already moved far enough for the list to scroll, so that it isn't a tap on what's there.
        val down = MotionEvent.obtain(event)
        down.action = MotionEvent.ACTION_DOWN
        down.offsetLocation(0f, slop + 1f)
        super.dispatchTouchEvent(down)
        down.recycle()
    }

    /** Whether what's under the finger isn't at its top yet, or the search box above it is still scrolled away. */
    private fun canScrollBack(event: MotionEvent): Boolean {
        val list = listAt(event) ?: return false
        if (list.canScrollVertically(-1)) return true
        var around = list.parent
        while (around is ViewGroup && around !== this) {
            if (around is CoordinatorLayout) {
                val bar = around.getChildAt(0)
                if (bar is AppBarLayout && bar.visibility == VISIBLE && bar.top < 0) return true
            }
            around = around.parent
        }
        return false
    }

    private fun listAt(event: MotionEvent): View? {
        // The open GIF category covers the panel's own page, whose list doesn't count then.
        var i = childCount - 1
        while (i >= 0) {
            val page = getChildAt(i--)
            if (page === handle || page.visibility != VISIBLE) continue
            return listIn(page, event.x - page.left, event.y - page.top)
        }
        return null
    }

    /** The view at [x], [y] in [view] that scrolls up and down. */
    private fun listIn(view: View, x: Float, y: Float): View? {
        if (view.canScrollVertically(1) || view.canScrollVertically(-1)) return view
        if (view !is ViewGroup) return null
        var i = view.childCount - 1
        while (i >= 0) {
            val child = view.getChildAt(i--)
            if (child.visibility != VISIBLE) continue
            if (x < child.left || x >= child.right || y < child.top || y >= child.bottom) continue
            listIn(child, x - child.left + child.scrollX, y - child.top + child.scrollY)?.let { return it }
        }
        return null
    }
}
