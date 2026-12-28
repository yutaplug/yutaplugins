package com.github.yutaplug.fixes.connectioninfo

import android.content.Context
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.discord.utilities.font.FontUtils
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.onboarding.PickRow

/** One number of a connection, like "106 Games", with one of Fixes' own icons before it if it has one. */
internal class ConnectionNumber(val value: String, val label: String, val icon: String? = null)

/** What a connection shares about its account. */
internal class ConnectionDetails(val since: String?, val numbers: List<ConnectionNumber>, val tags: List<String>) {
    val isEmpty get() = since == null && numbers.isEmpty() && tags.isEmpty()
}

/** A connection's row as newer Discord writes it: the name with its check, when it was made, and its numbers and tags. */
internal class ConnectionText(private val context: Context, private val resources: Resources?) {
    private val strong = ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE)
    private val faint = ThemeUi.color(context, "colorHeaderSecondary", Color.GRAY)
    private val normalFont = font("font_primary_normal")
    private val boldFont = font("font_primary_bold")

    fun write(name: String, verified: Boolean, details: ConnectionDetails?): CharSequence {
        val text = SpannableStringBuilder(name)
        if (verified) {
            text.append(' ')
            verifiedBadge()?.let { text.add("Verified", InlineIcon(it)) }
        }
        if (details == null || details.isEmpty) return text
        val from = text.length
        if (details.since != null) {
            text.append('\n')
            text.add("Member since ${details.since}", ForegroundColorSpan(faint), FontSpan(normalFont))
        }
        if (details.numbers.isNotEmpty() || details.tags.isNotEmpty()) text.append('\n')
        var first = true
        for (number in details.numbers) {
            if (!first) text.append(GAP)
            first = false
            number.icon?.let { PickRow.ownIcon(resources, it, null) }?.let {
                val size = ThemeUi.dp(context, 18)
                it.setBounds(0, 0, size, size)
                text.add(if (number.icon == DOTA) "Dota 2" else "Team Fortress 2", InlineIcon(it))
                text.append(' ')
            }
            text.add(number.value, ForegroundColorSpan(strong), FontSpan(boldFont))
            text.add(" " + number.label, ForegroundColorSpan(strong), FontSpan(normalFont))
        }
        for (tag in details.tags) {
            if (!first) text.append(GAP)
            first = false
            text.add(tag, FontSpan(normalFont), Pill(context, faint))
        }
        text.setSpan(RelativeSizeSpan(0.85f), from, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return text
    }

    private fun SpannableStringBuilder.add(words: String, vararg spans: Any) {
        val from = length
        append(words)
        for (span in spans) setSpan(span, from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** A check cut out of a badge in the text's color. */
    private fun verifiedBadge(): Drawable? {
        val badge = PickRow.ownIcon(resources, "new_icon_flowerstar", strong) ?: return null
        val check = PickRow.ownIcon(
            resources,
            "new_icon_verifiedcheck",
            ThemeUi.color(context, "colorBackgroundPrimary", Color.BLACK),
        ) ?: return null
        val size = ThemeUi.dp(context, 18)
        return LayerDrawable(arrayOf(badge, check)).apply { setBounds(0, 0, size, size) }
    }

    private fun font(name: String): Typeface? = FontUtils.INSTANCE.getThemedFont(context, ThemeUi.resourceId(name, "attr"))

    private companion object {
        const val GAP = "   "
        const val DOTA = "new_icon_dota2"
    }
}

/** Text in one of Discord's fonts. Android's own span for that needs Android 9. */
private class FontSpan(private val font: Typeface?) : MetricAffectingSpan() {
    override fun updateMeasureState(paint: TextPaint) {
        if (font != null) paint.typeface = font
    }

    override fun updateDrawState(paint: TextPaint) = updateMeasureState(paint)
}

/** Makes a line at least [height] high, around the middle of its text. */
private fun growLine(metrics: Paint.FontMetricsInt?, paint: Paint, height: Int) {
    if (metrics == null) return
    paint.getFontMetricsInt(metrics)
    val missing = height - (metrics.descent - metrics.ascent)
    if (missing <= 0) return
    metrics.ascent -= missing / 2
    metrics.descent += missing - missing / 2
    metrics.top = Math.min(metrics.top, metrics.ascent)
    metrics.bottom = Math.max(metrics.bottom, metrics.descent)
}

/** The middle of the text whose baseline is at [y]. */
private fun middleOf(paint: Paint, y: Int): Float = y + (paint.ascent() + paint.descent()) / 2f

/** An icon in place of the words it's set on, which screen readers still read. */
private class InlineIcon(private val icon: Drawable) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, metrics: Paint.FontMetricsInt?): Int {
        growLine(metrics, paint, icon.bounds.height())
        return icon.bounds.width()
    }

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        canvas.save()
        canvas.translate(x, middleOf(paint, y) - icon.bounds.height() / 2f)
        icon.draw(canvas)
        canvas.restore()
    }
}

/** A word in a rounded box, like Reddit's "Mod". */
private class Pill(context: Context, private val color: Int) : ReplacementSpan() {
    private val side = ThemeUi.dp(context, 8)
    private val height = ThemeUi.dp(context, 22)
    private val fill = ModernColors.button(context)
    private val box = RectF()

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, metrics: Paint.FontMetricsInt?): Int {
        growLine(metrics, paint, height)
        return Math.ceil(paint.measureText(text, start, end).toDouble()).toInt() + 2 * side
    }

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val middle = middleOf(paint, y)
        box.set(x, middle - height / 2f, x + paint.measureText(text, start, end) + 2 * side, middle + height / 2f)
        val before = paint.color
        paint.color = fill
        canvas.drawRoundRect(box, height / 2f, height / 2f, paint)
        paint.color = color
        canvas.drawText(text ?: "", start, end, x + side, y.toFloat(), paint)
        paint.color = before
    }
}

/** A thin line between the connections, from where their text starts. */
internal class ConnectionLines(context: Context) : RecyclerView.ItemDecoration() {
    private val paint = Paint().apply { color = ModernColors.line(context) }
    private val height = Math.max(1, ThemeUi.dp(context, 1))

    override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        var i = 0
        while (i < parent.childCount) {
            val row = parent.getChildAt(i++) as? TextView ?: continue
            if (parent.getChildAdapterPosition(row) <= 0) continue
            val rtl = row.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val left = if (rtl) row.left else row.left + row.compoundPaddingLeft
            val right = if (rtl) row.right - row.compoundPaddingRight else row.right
            canvas.drawRect(left.toFloat(), row.top.toFloat(), right.toFloat(), (row.top + height).toFloat(), paint)
        }
    }
}
