package com.github.yutaplug.fixes.modernlayout

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import com.github.yutaplug.fixes.ThemeUi

/**
 * The colors of newer Discord's cards. In its dark theme each is a bit lighter than what it's on, so here they're the
 * theme's text color, nearly see-through: that gives the same shades there, and fits every other theme. Cards and the
 * chat box get a custom theme's own backgrounds instead ([ThemeBackgrounds]), or what's chosen in [CardColorsFix].
 */
internal object ModernColors {
    private const val CARD = 0x0B
    private const val CHAT_BOX = 0x0C
    private const val BUTTON = 0x10
    private const val LINE = 0x10
    private const val HANDLE = 0x1B
    private const val PRESSED = 0x1A

    fun strong(context: Context): Int = ThemeUi.color(context, "colorInteractiveActive", Color.WHITE)

    private fun faint(context: Context, alpha: Int) = (strong(context) and 0xFFFFFF) or (alpha shl 24)

    /** A card on a page or sheet: with a custom theme, one of its own backgrounds. */
    fun card(context: Context) = CardColorsFix.card(context) ?: lift(context)

    /** The same shade without a custom theme's background. */
    fun lift(context: Context) = faint(context, CARD)

    fun chatBox(context: Context) =
        CardColorsFix.fill(CardPart.CHAT_BOX, context, "colorBackgroundPrimary") ?: chatBoxShade(context)

    fun chatBoxShade(context: Context) = faint(context, CHAT_BOX)

    fun button(context: Context) = faint(context, BUTTON)

    fun line(context: Context) = faint(context, LINE)

    fun handle(context: Context) = faint(context, HANDLE)

    fun pressed(context: Context) = faint(context, PRESSED)

    /** The red of options that delete something: newer Discord's on dark themes, this version's on light ones. */
    fun danger(context: Context): Int = if (isDark(context)) 0xFFF87E7A.toInt() else 0xFFED4245.toInt()

    /** The blurple of an open tab's title and line: a lighter one on dark themes, to stay readable. */
    fun accent(context: Context): Int = if (isDark(context)) 0xFF798DF9.toInt() else 0xFF5865F2.toInt()

    /** Whether the theme's text is light. */
    private fun isDark(context: Context): Boolean {
        val text = strong(context)
        return Color.red(text) + Color.green(text) + Color.blue(text) > 3 * 127
    }
}

/** What newer Discord's sheets are made of. */
internal object ModernShapes {
    /** [shape], which lights up while its view is pressed. [mask] is where: a nearly see-through shape would hide it. */
    fun pressable(context: Context, shape: Drawable, mask: Drawable): Drawable =
        RippleDrawable(ColorStateList.valueOf(ModernColors.pressed(context)), shape, mask)

    /** Rounds the top corners of a bottom sheet, whatever its background is (a Nitro theme's gradient too). */
    fun roundTop(sheet: View, radius: Int) {
        sheet.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                // The bottom corners are below the sheet.
                outline.setRoundRect(0, 0, view.width, view.height + radius, radius.toFloat())
            }
        }
        sheet.clipToOutline = true
    }
}

/** One row's part of a card: round where the card starts or ends, with a line under it when another row follows. */
internal class CardPiece(
    private val fill: Int,
    private val radius: Float,
    private val first: Boolean,
    private val last: Boolean,
    private val line: Int = 0,
    /** Where the line starts, from the row's start. */
    private val lineStart: Int = 0,
    private val lineHeight: Int = 1,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onBoundsChange(bounds: Rect) {
        val top = if (first) radius else 0f
        val bottom = if (last) radius else 0f
        path.reset()
        path.addRoundRect(RectF(bounds), floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom), Path.Direction.CW)
    }

    override fun draw(canvas: Canvas) {
        paint.color = fill
        canvas.drawPath(path, paint)
        if (last || line == 0) return
        paint.color = line
        val rtl = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && layoutDirection == View.LAYOUT_DIRECTION_RTL
        canvas.drawRect(
            (if (rtl) bounds.left else bounds.left + lineStart).toFloat(),
            (bounds.bottom - lineHeight).toFloat(),
            (if (rtl) bounds.right - lineStart else bounds.right).toFloat(),
            bounds.bottom.toFloat(),
            paint,
        )
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A rounded square in the middle of its view, whatever the view's size: where a button lights up. */
internal class CenteredSquare(private val size: Int, private val radius: Float, fill: Int = Color.WHITE) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
    private val square = RectF()

    override fun onBoundsChange(bounds: Rect) {
        val left = bounds.exactCenterX() - size / 2f
        val top = bounds.exactCenterY() - size / 2f
        square.set(left, top, left + size, top + size)
    }

    override fun draw(canvas: Canvas) = canvas.drawRoundRect(square, radius, radius, paint)

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** The short bar at the top of a sheet, in the middle. */
internal class SheetHandle(context: Context) : Drawable() {
    private val top = ThemeUi.dp(context, 8).toFloat()
    private val width = ThemeUi.dp(context, 36).toFloat()
    private val height = ThemeUi.dp(context, 4).toFloat()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ModernColors.handle(context) }

    override fun draw(canvas: Canvas) {
        val left = bounds.exactCenterX() - width / 2
        val y = bounds.top + top
        canvas.drawRoundRect(RectF(left, y, left + width, y + height), height / 2, height / 2, paint)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** [inner] in its own color: a row tints all its icons in one color, and its arrow is fainter than its icon. */
internal class OwnColor(private val inner: Drawable) : Drawable() {
    override fun draw(canvas: Canvas) {
        inner.bounds = bounds
        inner.draw(canvas)
    }

    override fun getIntrinsicWidth() = inner.intrinsicWidth

    override fun getIntrinsicHeight() = inner.intrinsicHeight

    override fun setTintList(tint: ColorStateList?) {}

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
