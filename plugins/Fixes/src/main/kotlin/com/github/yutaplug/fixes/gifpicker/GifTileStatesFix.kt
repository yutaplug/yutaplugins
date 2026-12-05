package com.github.yutaplug.fixes.gifpicker

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.databinding.GifItemViewBinding
import com.discord.utilities.drawable.DrawableCompat
import com.discord.widgets.chat.input.gifpicker.GifViewHolder
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi

/**
 * GIF picker tiles that haven't loaded were an empty box, even on newer Discord. Each tile's Fresco hierarchy gets a
 * spinner in its progress bar layer, which Fresco shows from the request's start until the image is set, and a
 * warning icon in its failure layer, for a GIF that couldn't load. Set once per tile when it's made, not per bind.
 */
internal class GifTileStatesFix :
    Fix(
        "GifTileStates",
        "GIF loading spinner",
        "GIFs in the GIF picker that are still loading show a spinner instead of an empty box, and ones that " +
            "couldn't load show a warning icon.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            GifViewHolder.Gif::class.java.getDeclaredConstructor(GifItemViewBinding::class.java),
            Hook { call ->
                try {
                    val holder = call.thisObject as GifViewHolder.Gif
                    val image = holder.itemView.findViewById<SimpleDraweeView>(Utils.getResId("gif_item_image", "id")) ?: return@Hook
                    dress(image)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the loading spinner to a GIF", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun dress(image: SimpleDraweeView) {
        val ctx = image.context
        val color = ThemeUi.color(ctx, "colorInteractiveNormal", 0xFFB9BBBE.toInt())
        val hierarchy = image.hierarchy
        // Fresco's layers: 3 is the progress bar, 5 the failure image.
        hierarchy.o(LAYER_PROGRESS, Spinner(ThemeUi.dp(ctx, 28).toFloat(), ThemeUi.dp(ctx, 3).toFloat(), color))
        val warning = Utils.getResId("ic_warning_circle_24dp", "drawable")
        if (warning != 0) {
            val icon = DrawableCompat.getDrawable(ctx, warning, ThemeUi.color(ctx, "colorTextMuted", 0xFF72767D.toInt()))
            hierarchy.o(LAYER_FAILURE, Centered(icon))
        }
    }

    /**
     * A turning arc, drawn at the center of its bounds. Fresco wraps its layers in its own drawable, so start/stop
     * don't reliably reach this one: it asks for its next frame each time it's drawn instead, and Fresco no longer
     * draws the layer once it's hidden (the GIF loaded or failed), which ends the turning.
     */
    private class Spinner(private val size: Float, stroke: Float, color: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            this.color = color
        }
        private val oval = RectF()
        private val tick = Runnable { invalidateSelf() }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val inset = paint.strokeWidth / 2
            val half = Math.min(size, Math.min(b.width(), b.height()).toFloat()) / 2 - inset
            if (half <= 0) return
            oval.set(b.exactCenterX() - half, b.exactCenterY() - half, b.exactCenterX() + half, b.exactCenterY() + half)
            val angle = (SystemClock.uptimeMillis() % TURN_MS) * 360f / TURN_MS
            canvas.drawArc(oval, angle, 270f, false, paint)
            unscheduleSelf(tick)
            scheduleSelf(tick, SystemClock.uptimeMillis() + FRAME_MS)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(filter: ColorFilter?) {
            paint.colorFilter = filter
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** [icon] at its own size in the middle of the tile (Fresco would stretch it to the whole tile). */
    private class Centered(private val icon: Drawable) : Drawable() {
        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = icon.intrinsicWidth
            val h = icon.intrinsicHeight
            val left = b.centerX() - w / 2
            val top = b.centerY() - h / 2
            icon.setBounds(left, top, left + w, top + h)
            icon.draw(canvas)
        }

        override fun setAlpha(alpha: Int) {
            icon.alpha = alpha
        }

        override fun setColorFilter(filter: ColorFilter?) {
            icon.colorFilter = filter
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private companion object {
        const val LAYER_PROGRESS = 3
        const val LAYER_FAILURE = 5
        const val TURN_MS = 900L
        const val FRAME_MS = 16L
    }
}
