package com.github.yutaplug.fixes.statusbubble

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * A thought bubble: a rounded box with two smaller circles coming out of its top, toward the avatar beside it. The box
 * starts [DOTS] dp from the top, which is the room for the circles.
 */
internal class BubbleShape(
    private val density: Float,
    /** Whether the avatar is on the right, in languages written that way. */
    private val rtl: Boolean,
    fill: Int,
    /** The color of the thin line around it, or 0 for none. */
    edge: Int,
) : Drawable() {
    private val inside = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = edge
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val outline = Path()

    override fun onBoundsChange(bounds: Rect) {
        // Half the line's width, or its outer half would be cut off.
        val inset = density / 2
        val top = bounds.top + DOTS * density
        val radius = CORNER * density
        outline.reset()
        outline.addRoundRect(
            RectF(bounds.left + inset, top, bounds.right - inset, bounds.bottom - inset),
            radius,
            radius,
            Path.Direction.CW,
        )
        val big = Path()
        big.addCircle(across(bounds, 22f), top + density, 9 * density, Path.Direction.CW)
        outline.op(big, Path.Op.UNION)
        outline.addCircle(across(bounds, 6f), bounds.top + 5.5f * density, 5 * density, Path.Direction.CW)
    }

    /** [distance] dp from the side the avatar is on. */
    private fun across(bounds: Rect, distance: Float): Float =
        if (rtl) bounds.right - distance * density else bounds.left + distance * density

    override fun draw(canvas: Canvas) {
        canvas.drawPath(outline, inside)
        if (line.color != 0) canvas.drawPath(outline, line)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {
        inside.colorFilter = filter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        const val DOTS = 16
        private const val CORNER = 18
    }
}
