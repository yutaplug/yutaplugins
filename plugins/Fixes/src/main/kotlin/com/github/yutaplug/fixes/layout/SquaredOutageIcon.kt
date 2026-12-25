package com.github.yutaplug.fixes.layout

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * The server list's "servers unavailable" icon with other corners. Discord's ([original]) is a picture of a red ring
 * around a mark, so the ring is drawn again as a rounded square and only the mark is taken from the picture.
 */
internal class SquaredOutageIcon(val original: Drawable) : Drawable() {
    var radius = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidateSelf()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    override fun getIntrinsicWidth() = original.intrinsicWidth

    override fun getIntrinsicHeight() = original.intrinsicHeight

    override fun draw(canvas: Canvas) {
        val bounds = bounds
        val ring = bounds.width() * RING
        box.set(bounds)
        paint.color = RING_COLOR
        canvas.drawRoundRect(box, radius, radius, paint)
        box.inset(ring, ring)
        paint.color = FILL_COLOR
        val inner = Math.max(0f, radius - ring)
        canvas.drawRoundRect(box, inner, inner, paint)

        val save = canvas.save()
        box.set(bounds)
        box.inset(bounds.width() * MARK_INSET, bounds.height() * MARK_INSET)
        canvas.clipRect(box)
        original.bounds = bounds
        original.draw(canvas)
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        /** The picture's own colors and ring (8 of its 184 pixels). */
        const val RING_COLOR = 0xFFF04747.toInt()
        const val FILL_COLOR = 0xFF413338.toInt()
        const val RING = 8f / 184f

        /** The mark is well inside the picture's middle, where there's only the fill around it. */
        const val MARK_INSET = 0.3f
    }
}
