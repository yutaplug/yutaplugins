package com.github.yutaplug.fixes.modernlayout

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi

/**
 * What the channel list is on: its own color, and with a see-through theme everything under it, down to the theme's
 * picture or gradient behind the whole screen. The bar covers the list with it, so it looks see-through without the
 * list's rows showing.
 *
 * It's read from the views around the list, whoever colored them (Discord, New themes, Themes or Themer), and only
 * while the bar is being drawn, which isn't each frame.
 *
 * The other tabs' pages work the same ([PagesBehind]): [side] is the page, and [list] is in it, or null for the page's
 * own view.
 */
internal class BehindLists(
    private val bar: View,
    private val side: String = "panel_left",
    private val list: String? = "widget_channels_list_container",
) {
    private var lists: View? = null
    private val here = IntArray(2)
    private val there = IntArray(2)
    private val paint = Paint()

    private fun side(): View? = (bar.parent as? View)?.findViewById(ThemeUi.resourceId(side, "id"))

    private fun lists(): View? {
        lists?.let { if (it.isAttachedToWindow) return it }
        val side = side()
        val found = if (list == null) (side as? ViewGroup)?.getChildAt(0) else side?.findViewById(ThemeUi.resourceId(list, "id"))
        return found.also { lists = it }
    }

    /** The views with a background, from the lowest one that hides what's under it to the channel list. */
    private fun layers(): List<View>? {
        var view = lists() ?: return null
        val under = if (moves()) bar.rootView else null
        val found = ArrayList<View>()
        while (true) {
            val back = view.background
            if (back != null || view === under) found.add(view)
            if (back != null && hides(back)) break
            view = view.parent as? View ?: break
        }
        found.reverse()
        return found
    }

    @Suppress("DEPRECATION")
    private fun hides(back: Drawable) =
        if (back is ColorDrawable) back.color ushr 24 == 0xFF else back.opacity == PixelFormat.OPAQUE

    /** A theme's moving picture: a view of its own under everything else, as Themes adds it. */
    private fun movingPicture(): View? = (bar.rootView as? ViewGroup)?.getChildAt(0) as? SimpleDraweeView

    /** Whether what's behind moves. The bar's copy of it wouldn't. */
    fun moves() = movingPicture() != null

    /** Whether the list has its size, so [draw] and [average] can work. */
    fun isReady(): Boolean {
        val layers = layers() ?: return false
        for (layer in layers) {
            if (layer.width == 0) return false
            // A background gets its size the first time it's drawn.
            val back = layer.background ?: continue
            if (back !is ColorDrawable && back.bounds.isEmpty) return false
        }
        return true
    }

    /** The one color it all comes down to, or null when there's a picture or gradient in it. */
    fun color(): Int? {
        if (moves()) return null
        var color = under()
        for (layer in layers() ?: return null) {
            val back = layer.background as? ColorDrawable ?: return null
            color = ColorUtils.compositeColors(back.color, color)
        }
        return color
    }

    /** About which color it has behind [view], for what can only be in one color. Null if it can't be read. */
    fun average(view: View): Int? {
        if (view.width == 0 || view.height == 0) return null
        val bitmap = Bitmap.createBitmap(SAMPLE, SAMPLE, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bitmap)
            canvas.scale(SAMPLE / view.width.toFloat(), SAMPLE / view.height.toFloat())
            draw(canvas, view, Rect(0, 0, view.width, view.height))
            val pixels = IntArray(SAMPLE * SAMPLE)
            bitmap.getPixels(pixels, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE)
            var red = 0
            var green = 0
            var blue = 0
            for (pixel in pixels) {
                red += Color.red(pixel)
                green += Color.green(pixel)
                blue += Color.blue(pixel)
            }
            Color.rgb(red / pixels.size, green / pixels.size, blue / pixels.size)
        } catch (_: Throwable) {
            // Some pictures can only be drawn on the screen.
            null
        } finally {
            bitmap.recycle()
        }
    }

    /** Draws the part of it that's behind [area] of [view]. */
    fun draw(canvas: Canvas, view: View, area: Rect) {
        canvas.save()
        canvas.clipRect(area)
        fill(canvas, area, under())
        val layers = layers()
        if (layers == null) {
            fill(canvas, area, ThemeUi.color(bar.context, "colorBackgroundSecondary", Color.BLACK))
        } else {
            place(view, here)
            val moving = movingPicture()
            for (layer in layers) {
                val back = layer.background
                if (back is ColorDrawable) {
                    fill(canvas, area, back.color)
                } else if (back != null) {
                    place(layer, there)
                    canvas.save()
                    canvas.translate((there[0] - here[0]).toFloat(), (there[1] - here[1]).toFloat())
                    back.draw(canvas)
                    canvas.restore()
                }
                if (moving != null && layer === bar.rootView) {
                    canvas.save()
                    canvas.translate(-here[0].toFloat(), -here[1].toFloat())
                    moving.draw(canvas)
                    canvas.restore()
                }
            }
        }
        canvas.restore()
    }

    private fun fill(canvas: Canvas, area: Rect, color: Int) {
        paint.color = color
        canvas.drawRect(area, paint)
    }

    private fun under() = if (hasLightText(bar)) Color.BLACK else Color.WHITE

    /** Where [view] is on the screen when nothing is moved: the bar is drawn once, also while it slides in. */
    private fun place(view: View, into: IntArray) {
        var x = 0
        var y = 0
        var at: View? = view
        while (at != null) {
            x += at.left
            y += at.top
            val parent = at.parent as? View
            if (parent != null) {
                x -= parent.scrollX
                y -= parent.scrollY
            }
            at = parent
        }
        into[0] = x
        into[1] = y
    }

    /**
     * From where to where the side with the lists is, in [view]. False while it has no size. On a phone it's all of
     * [view]: next to the lists are only a gap and the chat's edge, which showed next to and under the card.
     */
    fun edges(view: View, into: IntArray): Boolean {
        val side = side() ?: return false
        if (side.width == 0) return false
        if (view.width - side.width < ThemeUi.dp(view.context, MIN_CHAT)) {
            into[0] = 0
            into[1] = view.width
            return true
        }
        place(side, there)
        place(view, here)
        into[0] = there[0] - here[0]
        into[1] = into[0] + side.width
        return true
    }

    companion object {
        private const val SAMPLE = 8

        /** In dp: with this much of the chat next to the lists, it's in use there, as on tablets. */
        private const val MIN_CHAT = 160

        fun hasLightText(view: View) =
            ColorUtils.calculateLuminance(ModernColors.strong(view.context) or (0xFF shl 24)) > 0.5
    }
}

/**
 * The lists fade out behind the bar, like in newer Discord: nothing of them shows from [solidAt] down, the middle of
 * the card. On wide screens only over the side with the lists, as the chat is next to it.
 */
internal class ListFade(private val bar: View, private val solidAt: Int) : Drawable() {
    /** What fades out now, if anything. */
    var over: BehindLists? = null
        set(value) {
            if (field === value) return
            field = value
            invalidateSelf()
        }

    private val edges = IntArray(2)

    override fun draw(canvas: Canvas) {
        val behind = over ?: return
        if (solidAt <= 0 || behind.moves() || !behind.edges(bar, edges)) return
        // While the keyboard covers the bar, there's room for it above the card.
        val top = bounds.top + bar.paddingTop
        val area = Rect(Math.max(edges[0], bounds.left), top, Math.min(edges[1], bounds.right), bounds.bottom)
        if (area.isEmpty) return
        val color = behind.color()
        val end = (top + solidAt).toFloat()
        val paint = Paint(Paint.DITHER_FLAG)
        val full = color ?: Color.BLACK
        paint.shader =
            LinearGradient(0f, top.toFloat(), 0f, end, full and 0xFFFFFF, full, Shader.TileMode.CLAMP)
        if (color != null) {
            canvas.drawRect(area, paint)
            return
        }
        val layer = canvas.saveLayer(
            area.left.toFloat(),
            area.top.toFloat(),
            area.right.toFloat(),
            area.bottom.toFloat(),
            null,
        )
        behind.draw(canvas, bar, area)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        canvas.drawRect(area, paint)
        canvas.restoreToCount(layer)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * What the card has over what the lists are on: a bit of light, like in newer Discord, or the color a custom theme gives
 * Discord's bottom tabs ([tabs], null when it leaves them alone).
 */
internal class CardCover(context: Context, private val tabs: Int?) {
    private val lift = ModernColors.lift(context)

    /** [under] is what the lists are on, or null when that's a picture. */
    fun over(under: Int?): Int {
        if (tabs == null || tabs ushr 24 == 0) return lift
        // In the lists' own color the card wouldn't show.
        return if (under != null && ColorUtils.compositeColors(tabs, under) == under) lift else tabs
    }

    companion object {
        /** Discord's own colors for its tabs: `primary_dark_800` in the dark and black themes, `primary_light_130`. */
        private const val DARK = 0xFF18191C.toInt()
        private const val LIGHT = 0xFFF2F3F5.toInt()

        /**
         * The tabs' color, if a custom theme set it. [views] are the ones Discord fills with it, from the lowest: one
         * over the other, as they looked, since a see-through color adds up.
         */
        fun customTabs(vararg views: View): Int? {
            var color = Color.TRANSPARENT
            for (view in views) {
                val back = view.background as? ColorDrawable ?: return null
                color = ColorUtils.compositeColors(back.color, color)
            }
            return if (color == DARK || color == LIGHT) null else color
        }
    }
}

/** The card's own look: what the lists are on under its [cover], with a nameplate's color over it toward its end. */
internal class CardBack(
    private val card: View,
    private val behind: BehindLists,
    private val cover: CardCover,
) : Drawable() {
    /** The nameplate's color, or 0 for none. */
    var plate = 0
        set(value) {
            if (field == value) return
            field = value
            invalidateSelf()
        }

    private val paint = Paint(Paint.DITHER_FLAG)

    override fun draw(canvas: Canvas) {
        behind.draw(canvas, card, bounds)
        paint.shader = null
        paint.color = cover.over(behind.color())
        canvas.drawRect(bounds, paint)
        if (plate == 0) return
        val rtl = card.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val width = bounds.width().toFloat()
        val start = bounds.left + width * (if (rtl) 1 - PLATE_START else PLATE_START)
        val end = (if (rtl) bounds.left else bounds.right).toFloat()
        val clear = plate and 0xFFFFFF
        paint.color = Color.BLACK
        paint.shader = LinearGradient(start, 0f, end, 0f, clear, clear or (PLATE_ALPHA shl 24), Shader.TileMode.CLAMP)
        canvas.drawRect(bounds, paint)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.OPAQUE

    private companion object {
        // Measured in newer Discord's bar.
        const val PLATE_START = 0.2f
        const val PLATE_ALPHA = 0x3F
    }
}
