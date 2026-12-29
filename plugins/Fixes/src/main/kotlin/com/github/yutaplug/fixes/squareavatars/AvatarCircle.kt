package com.github.yutaplug.fixes.squareavatars

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

/**
 * One of Discord's circles around an avatar (the speaking ring in calls, the border on profiles), in the avatars'
 * shape at any size. A circle again when avatars are round in its [place].
 */
internal class AvatarCircle(circle: GradientDrawable, private val place: AvatarPlace) : Drawable() {
    private val inner = circle.mutate() as GradientDrawable

    fun reshape() {
        val corner = AvatarShape.cornerAt(place)
        if (corner == null) {
            inner.shape = GradientDrawable.OVAL
        } else {
            inner.shape = GradientDrawable.RECTANGLE
            inner.cornerRadius = Math.min(bounds.width(), bounds.height()) * corner
        }
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) {
        inner.bounds = bounds
        reshape()
    }

    override fun draw(canvas: Canvas) = inner.draw(canvas)

    override fun setAlpha(alpha: Int) {
        inner.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(filter: ColorFilter?) {
        inner.colorFilter = filter
        invalidateSelf()
    }

    override fun setTintList(tint: ColorStateList?) {
        inner.setTintList(tint)
        invalidateSelf()
    }

    override fun setTintMode(mode: PorterDuff.Mode?) {
        inner.setTintMode(mode)
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
