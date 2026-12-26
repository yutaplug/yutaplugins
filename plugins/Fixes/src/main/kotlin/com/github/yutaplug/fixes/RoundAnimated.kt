package com.github.yutaplug.fixes

import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import com.facebook.drawee.generic.GenericDraweeHierarchy
import com.facebook.drawee.view.DraweeView

/**
 * Keeps animated pictures round. Fresco has two ways to round one: cutting its corners off, which it can only do with
 * a still picture (an animated one stays square, with "Don't know how to round that drawable" in the log), and
 * painting over them in the color of what's behind. Discord uses the first for most avatars, as they're never animated
 * there. So the view itself is clipped to the shape Discord gave the picture, which fits any background.
 */
internal object RoundAnimated : ViewOutlineProvider() {
    /** Fresco's way of cutting the corners off (RoundingParams.RoundingMethod.BITMAP_ONLY). */
    private const val CUT = 2

    /**
     * For a [view] that gets an animated picture. It can stay when the view gets a still one, which has the same shape.
     * Does nothing where the corners are painted over, or where something else clips the view already.
     */
    fun apply(view: View) {
        if (view.outlineProvider === this) {
            // Its shape may have changed since.
            view.invalidateOutline()
            return
        }
        if (view.clipToOutline || rounding(view)?.a != CUT) return
        view.outlineProvider = this
        view.clipToOutline = true
    }

    private fun rounding(view: View) = ((view as? DraweeView<*>)?.hierarchy as? GenericDraweeHierarchy)?.c

    override fun getOutline(view: View, outline: Outline) {
        val left = view.paddingLeft
        val top = view.paddingTop
        val right = view.width - view.paddingRight
        val bottom = view.height - view.paddingBottom
        val rounding = rounding(view)?.takeIf { it.a == CUT }
        val corners = rounding?.c
        if (right <= left || bottom <= top || rounding == null) {
            outline.setRect(0, 0, view.width, view.height)
        } else if (rounding.b) {
            // The biggest circle that fits, in the middle, like Fresco's.
            val size = Math.min(right - left, bottom - top)
            val x = left + (right - left - size) / 2
            val y = top + (bottom - top - size) / 2
            outline.setOval(x, y, x + size, y + size)
        } else {
            outline.setRoundRect(left, top, right, bottom, corners?.get(0) ?: 0f)
        }
    }
}
