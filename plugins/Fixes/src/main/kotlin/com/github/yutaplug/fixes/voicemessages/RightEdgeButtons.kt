package com.github.yutaplug.fixes.voicemessages

import android.animation.LayoutTransition
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText

/**
 * Keeps the buttons right of the text (the emoji button) at the chat box's right edge while the box changes size.
 *
 * Discord animates the edges of [input] (`main_input_container`), but what's in it already has its final place, counted
 * from the left edge. So when you start typing and the buttons on the left fold away, the emoji button was drawn past
 * the box's right edge, out of sight, and slid in with the left one.
 */
internal class RightEdgeButtons(private val bar: ViewGroup, private val input: ViewGroup) {
    /** [input]'s width in its last real layout: the animation sets its edges without one. */
    private var laidOutWidth = input.width
    private var observed: ViewTreeObserver? = null

    private val noteWidth = View.OnLayoutChangeListener { _, left, _, right, _, _, _, _, _ -> laidOutWidth = right - left }

    /** Only there while the box is moving. */
    private val follow = ViewTreeObserver.OnPreDrawListener {
        // Buttons that come or go inside the box are moved by an animation of their own.
        val movesItself = input.layoutTransition?.isChangingLayout == true
        shift(if (movesItself) 0f else (input.width - laidOutWidth).toFloat())
        true
    }

    private val moves = object : LayoutTransition.TransitionListener {
        override fun startTransition(transition: LayoutTransition, container: ViewGroup, view: View, type: Int) {
            if (view !== input || observed != null) return
            observed = input.viewTreeObserver.also { it.addOnPreDrawListener(follow) }
        }

        override fun endTransition(transition: LayoutTransition, container: ViewGroup, view: View, type: Int) {
            if (view === input) rest()
        }
    }

    fun start() {
        input.addOnLayoutChangeListener(noteWidth)
        bar.layoutTransition?.addTransitionListener(moves)
    }

    fun stop() {
        input.removeOnLayoutChangeListener(noteWidth)
        bar.layoutTransition?.removeTransitionListener(moves)
        rest()
    }

    private fun rest() {
        val observer = observed ?: return
        observed = null
        // The one it was added to is dead once the chat box left the screen; its listeners moved to the current one.
        (if (observer.isAlive) observer else input.viewTreeObserver).removeOnPreDrawListener(follow)
        shift(0f)
    }

    private fun shift(by: Float) {
        var i = input.childCount - 1
        while (i >= 0) {
            val button = input.getChildAt(i--)
            if (button is EditText) return
            if (button.translationX != by) button.translationX = by
        }
    }
}
