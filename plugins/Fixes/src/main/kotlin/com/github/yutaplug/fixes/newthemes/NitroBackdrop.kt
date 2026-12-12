package com.github.yutaplug.fixes.newthemes

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * A Nitro theme's gradient, drawn the way CSS draws `linear-gradient(<angle>, ...)` over a box: the line runs through
 * the middle at [NitroTheme.angle] (0 up, clockwise), just long enough for the corners to get the first and last
 * colors, then [layer] (a see-through color) over it. Set behind a window or sheet, with Discord's panel colors over
 * it; the circles on the Appearance page have no layer.
 */
internal class NitroBackdrop(private val theme: NitroTheme, private val layer: Int) : Drawable() {
    private val paint = Paint(Paint.DITHER_FLAG)
    private val cover = Paint().apply { color = layer }

    override fun onBoundsChange(bounds: Rect) {
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        if (width <= 0f || height <= 0f) return
        val radians = Math.toRadians(theme.angle.toDouble())
        val dx = Math.sin(radians).toFloat()
        val dy = (-Math.cos(radians)).toFloat()
        val half = (Math.abs(width * dx) + Math.abs(height * dy)) / 2f
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        paint.shader = LinearGradient(
            cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half,
            theme.colors, theme.stops, Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds, paint)
        if ((layer ushr 24) != 0) canvas.drawRect(bounds, cover)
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
