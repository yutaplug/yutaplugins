package com.github.yutaplug.fixes

import android.animation.LayoutTransition
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.EditText

/**
 * For fixes that put a button inside the chat box's `main_input_container` and show or hide it as the text changes.
 *
 * Discord animates that container's layout changes, and Android's layout animation also animates each view's scroll:
 * it notes the text field's scroll before the field has followed its new text, and puts that old scroll back when it
 * ends. After sending a message too long for the box (which scrolls past 5 lines), the empty box stayed scrolled, with
 * its hint cut off or out of sight. Here the animation leaves the scroll alone, and the cursor is brought back into
 * view once the field has its final size.
 */
internal object ChatBoxScroll {
    private val followCursor = object : LayoutTransition.TransitionListener {
        override fun startTransition(transition: LayoutTransition, container: ViewGroup, view: View, type: Int) {}

        override fun endTransition(transition: LayoutTransition, container: ViewGroup, view: View, type: Int) {
            if (view !is EditText) return
            val cursor = view.selectionEnd
            if (cursor >= 0) view.bringPointIntoView(cursor)
        }
    }

    /** [input] is the chat box's `main_input_container`. Doing it again for the same one changes nothing. */
    fun keepRight(input: ViewGroup) {
        val transition = input.layoutTransition ?: return
        if (transition.transitionListeners?.contains(followCursor) == true) return
        transition.setAnimator(LayoutTransition.CHANGE_APPEARING, moveAndResize())
        transition.setAnimator(LayoutTransition.CHANGE_DISAPPEARING, moveAndResize())
        transition.addTransitionListener(followCursor)
    }

    /** Android's own animation without `scrollX` and `scrollY`. The values are placeholders it fills in per view. */
    private fun moveAndResize() = ObjectAnimator.ofPropertyValuesHolder(
        null as Any?,
        PropertyValuesHolder.ofInt("left", 0, 1),
        PropertyValuesHolder.ofInt("top", 0, 1),
        PropertyValuesHolder.ofInt("right", 0, 1),
        PropertyValuesHolder.ofInt("bottom", 0, 1),
    ).apply { interpolator = DecelerateInterpolator() }
}
