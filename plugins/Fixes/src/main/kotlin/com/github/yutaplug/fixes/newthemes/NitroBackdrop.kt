package com.github.yutaplug.fixes.newthemes

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View

/**
 * A Nitro theme's gradient, drawn the way CSS draws `linear-gradient(<angle>, ...)` over a box: the line runs through
 * the middle at [NitroTheme.angle] (0 up, clockwise), just long enough for the corners to get the first and last
 * colors, then [layer] (a see-through color) over it. Set behind a window or sheet, with Discord's panel colors over
 * it; the circles on the Appearance page have no layer.
 *
 * Given the [view] it's the background of, the gradient is laid out over that view's whole window instead, from where
 * the view rests in it (translations left out): a panel that slides over others keeps the window's gradient at
 * rest, with no seam where it ends, and takes it along as it slides.
 */
internal class NitroBackdrop(
    private val theme: NitroTheme,
    private val layer: Int,
    private val view: View? = null,
) : Drawable() {
    private val paint = Paint(Paint.DITHER_FLAG)
    private val cover = Paint().apply { color = layer }

    override fun onBoundsChange(bounds: Rect) {
        val frame = frame(bounds)
        val width = frame.width().toFloat()
        val height = frame.height().toFloat()
        if (width <= 0f || height <= 0f) return
        val radians = Math.toRadians(theme.angle.toDouble())
        val dx = Math.sin(radians).toFloat()
        val dy = (-Math.cos(radians)).toFloat()
        val half = (Math.abs(width * dx) + Math.abs(height * dy)) / 2f
        val cx = frame.exactCenterX()
        val cy = frame.exactCenterY()
        paint.shader = LinearGradient(
            cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half,
            theme.colors, theme.stops, Shader.TileMode.CLAMP,
        )
    }

    /** The box the gradient covers: [bounds], or [view]'s window in the view's own coordinates. */
    private fun frame(bounds: Rect): Rect {
        val view = view ?: return bounds
        val root = view.rootView
        if (root == null || root === view || root.width <= 0 || root.height <= 0) return bounds
        // Without any translation, also of what it's in: the chat's toolbar is made while the chat is slid aside.
        var left = 0
        var top = 0
        var at: View = view
        while (at !== root) {
            val parent = at.parent as? View ?: break
            left += parent.scrollX - at.left
            top += parent.scrollY - at.top
            at = parent
        }
        return Rect(left, top, left + root.width, top + root.height)
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds, paint)
        if ((layer ushr 24) != 0) canvas.drawRect(bounds, cover)
    }

    /**
     * Draws the part of this backdrop that shows at [area] of [canvas], whose origin is at ([dx], [dy]) in the box of
     * the view this is the background of: for something drawn over that view that must look like the backdrop.
     */
    fun drawPart(canvas: Canvas, area: Rect, dx: Float, dy: Float) {
        if (paint.shader == null) return
        canvas.save()
        canvas.clipRect(area)
        canvas.translate(-dx, -dy)
        draw(canvas)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
