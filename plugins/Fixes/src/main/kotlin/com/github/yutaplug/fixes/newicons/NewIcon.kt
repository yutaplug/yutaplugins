package com.github.yutaplug.fixes.newicons

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.TypedValue
import com.aliucord.Logger

/**
 * One of 126.21's icons, drawn as newer Discord's. Android's drawable cache makes a drawable from it each time one is
 * asked for; they share one picture, which is drawn the first time.
 *
 * All sizes are in dp. The new icon is a square of [size] around ([x], [y]), in a picture as big as the old icon.
 */
internal class NewIcon private constructor(
    private val own: Resources,
    private val logger: Logger,
    private val name: String,
    private val width: Float,
    private val height: Float,
    /** The old icon's color, "?" and a theme attribute's name, or all zeros for the new icon's own colors. */
    private val color: String,
    private val size: Float,
    private val x: Float,
    private val y: Float,
    extras: List<String>,
) : Drawable.ConstantState() {
    private val circle = extras.firstOrNull { it.startsWith("circle=") }?.let { Color.parseColor("#" + it.substring(7)) }
    private val whiteUnder = "under" in extras
    private val redDot = "dot" in extras
    private val mirrored = "mirror" in extras

    private var picture: Bitmap? = null
    private var pictureColor = 0

    override fun getChangingConfigurations(): Int = 0

    override fun newDrawable(): Drawable = newDrawable(null, null)

    override fun newDrawable(resources: Resources?): Drawable = newDrawable(resources, null)

    override fun newDrawable(resources: Resources?, theme: Resources.Theme?): Drawable {
        val used = resources ?: own
        val drawable = try {
            BitmapDrawable(used, picture(used, colorIn(theme)))
        } catch (e: Throwable) {
            logger.error("Couldn't draw the new icon $name", e)
            BitmapDrawable(used, null as Bitmap?)
        }
        if (mirrored) drawable.isAutoMirrored = true
        return drawable
    }

    /** Whether [drawable] is one of this icon's. */
    fun drew(drawable: Drawable?): Boolean = drawable is BitmapDrawable && picture != null && drawable.bitmap === picture

    private fun colorIn(theme: Resources.Theme?): Int {
        if (color[0] != '?') return Color.parseColor("#$color")
        val attribute = if (color.startsWith("?android:")) {
            Resources.getSystem().getIdentifier(color.substring(9), "attr", "android")
        } else {
            com.aliucord.Utils.appContext.resources.getIdentifier(color.substring(1), "attr", "com.discord")
        }
        val value = TypedValue()
        if (theme == null || attribute == 0 || !theme.resolveAttribute(attribute, value, true)) return FALLBACK
        if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT && value.type <= TypedValue.TYPE_LAST_COLOR_INT) return value.data
        if (value.resourceId == 0) return FALLBACK
        return theme.resources.getColorStateList(value.resourceId, theme).defaultColor
    }

    @Synchronized
    private fun picture(resources: Resources, color: Int): Bitmap {
        val density = resources.displayMetrics.density
        val w = Math.max(1, Math.round(width * density))
        val h = Math.max(1, Math.round(height * density))
        picture?.let { if (it.width == w && it.height == h && pictureColor == color) return it }

        val id = own.getIdentifier("new_icon_$name", "drawable", "com.github.yutaplug.fixes")
        val options = BitmapFactory.Options()
        options.inScaled = false
        val icon = BitmapFactory.decodeResource(own, id, options) ?: throw IllegalStateException("No picture")
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.density = resources.displayMetrics.densityDpi
        val canvas = Canvas(bitmap)
        canvas.scale(density, density)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (circle != null) {
            paint.color = circle
            canvas.drawCircle(x, y, size / CIRCLE_SHARE / 2, paint)
        }
        if (whiteUnder) {
            // The sign in the icon's circle is a hole, and the old icon's was white.
            paint.color = Color.WHITE
            canvas.drawCircle(x, y, size * 0.3f, paint)
        }
        paint.color = Color.BLACK
        if (color != 0) {
            paint.alpha = Color.alpha(color)
            paint.colorFilter = PorterDuffColorFilter(color or (0xFF shl 24), PorterDuff.Mode.SRC_IN)
        }
        val side = Math.max(1, Math.round(size * density))
        if (side < icon.width && icon.width == icon.height) {
            // On whole pixels, so it isn't blurred again.
            val small = shrink(icon, side)
            small.density = Bitmap.DENSITY_NONE
            canvas.save()
            canvas.scale(1 / density, 1 / density)
            canvas.drawBitmap(
                small,
                Math.round((x - size / 2) * density).toFloat(),
                Math.round((y - size / 2) * density).toFloat(),
                paint,
            )
            canvas.restore()
            small.recycle()
        } else {
            canvas.drawBitmap(icon, null, RectF(x - size / 2, y - size / 2, x + size / 2, y + size / 2), paint)
        }
        if (redDot) {
            paint.colorFilter = null
            paint.color = RED
            canvas.drawCircle(width * 0.78f, height * 0.78f, width * 0.17f, paint)
        }
        icon.recycle()
        picture = bitmap
        pictureColor = color
        return bitmap
    }

    /**
     * [icon], a square, made [side] pixels wide, each one the average of all the pixels it covers. Android only looks at
     * the four nearest ones, which leaves out some of the icon below half its size: its edges came out jagged.
     */
    private fun shrink(icon: Bitmap, side: Int): Bitmap {
        val from = icon.width
        val pixels = IntArray(from * from)
        icon.getPixels(pixels, 0, from, 0, 0, from, from)
        // Alpha, red, green and blue (times alpha) of each pixel: first made narrower, then lower.
        val rows = FloatArray(side * from * 4)
        val result = IntArray(side * side)
        val step = from.toFloat() / side
        var to = 0
        while (to < side) {
            val start = to * step
            val end = Math.min(from.toFloat(), start + step)
            var i = start.toInt()
            while (i < end) {
                val share = (Math.min(i + 1f, end) - Math.max(i.toFloat(), start)) / step
                var row = 0
                while (row < from) {
                    val pixel = pixels[row * from + i]
                    val alpha = (pixel ushr 24) * share
                    val at = (row * side + to) * 4
                    rows[at] += alpha
                    rows[at + 1] += alpha * ((pixel shr 16) and 0xFF)
                    rows[at + 2] += alpha * ((pixel shr 8) and 0xFF)
                    rows[at + 3] += alpha * (pixel and 0xFF)
                    row++
                }
                i++
            }
            to++
        }
        var y = 0
        while (y < side) {
            val start = y * step
            val end = Math.min(from.toFloat(), start + step)
            var x = 0
            while (x < side) {
                var alpha = 0f
                var red = 0f
                var green = 0f
                var blue = 0f
                var i = start.toInt()
                while (i < end) {
                    val share = (Math.min(i + 1f, end) - Math.max(i.toFloat(), start)) / step
                    val at = (i * side + x) * 4
                    alpha += rows[at] * share
                    red += rows[at + 1] * share
                    green += rows[at + 2] * share
                    blue += rows[at + 3] * share
                    i++
                }
                if (alpha > 0f) {
                    result[y * side + x] = Color.argb(
                        Math.min(255, Math.round(alpha)),
                        Math.min(255, Math.round(red / alpha)),
                        Math.min(255, Math.round(green / alpha)),
                        Math.min(255, Math.round(blue / alpha)),
                    )
                }
                x++
            }
            y++
        }
        return Bitmap.createBitmap(result, side, side, Bitmap.Config.ARGB_8888)
    }

    companion object {
        private const val FALLBACK = 0xFFB9BBBE.toInt()
        private const val RED = 0xFFED4245.toInt()

        /** How much of its circle an icon on one takes. */
        private const val CIRCLE_SHARE = 0.6f

        /** Reads a line of `new_icons.txt`: new icon, width, height, color, size, x, y and extras. */
        fun parse(line: String, own: Resources, logger: Logger): NewIcon {
            val parts = line.split(' ')
            return NewIcon(
                own,
                logger,
                parts[0],
                parts[1].toFloat(),
                parts[2].toFloat(),
                parts[3],
                parts[4].toFloat(),
                parts[5].toFloat(),
                parts[6].toFloat(),
                if (parts.size > 7) parts[7].split(',') else emptyList(),
            )
        }
    }
}
