package com.github.yutaplug.fixes.markdown

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.LeadingMarginSpan
import android.text.style.LineBackgroundSpan
import android.text.style.MetricAffectingSpan
import android.text.style.UpdateAppearance
import com.aliucord.api.SettingsAPI

/**
 * Flags for the margin span of a block [depth] blocks deep. Android adds leading margins up in span priority order, so
 * an outer block needs a higher priority to come first (quote bar, then list marker, then text). The priority also
 * keeps that order when spans are moved, as when a game mention's text is filled in.
 */
internal fun blockSpanFlags(depth: Int): Int =
    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or (Math.max(1, Math.min(255, 200 - depth)) shl Spanned.SPAN_PRIORITY_SHIFT)

/**
 * Draws one line's slice of a rounded box. Only the box's first line has rounded top corners and only its last line
 * rounded bottom ones, so the box looks right however many of its lines are drawn at a time.
 */
private fun drawBoxSlice(
    canvas: Canvas,
    paint: Paint,
    area: RectF,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    isFirst: Boolean,
    isLast: Boolean,
    radius: Float,
) {
    val half = if (paint.style == Paint.Style.STROKE) paint.strokeWidth / 2f else 0f
    // Corners that aren't drawn on this line are pushed out of the clip.
    val beyond = radius * 2 + paint.strokeWidth
    area.set(
        left + half,
        if (isFirst) top + half else top - beyond,
        right - half,
        if (isLast) bottom - half else bottom + beyond,
    )
    val saved = canvas.save()
    canvas.clipRect(left - beyond, top, right + beyond, bottom)
    canvas.drawRoundRect(area, radius, radius, paint)
    canvas.restoreToCount(saved)
}

private fun Spanned.startsOn(span: Any, lineStart: Int) = getSpanStart(span) >= lineStart

private fun Spanned.endsOn(span: Any, lineEnd: Int) = getSpanEnd(span) <= lineEnd

/** A quote's bar, as Discord draws it. */
internal class QuoteBarSpan(private val color: Int, private val bar: Int, private val gap: Int) : LeadingMarginSpan {
    private val area = RectF()

    override fun getLeadingMargin(first: Boolean): Int = bar + gap

    override fun drawLeadingMargin(
        canvas: Canvas,
        paint: Paint,
        x: Int,
        dir: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence,
        start: Int,
        end: Int,
        first: Boolean,
        layout: Layout,
    ) {
        val marked = text as? Spanned ?: return
        val color = paint.color
        val style = paint.style
        paint.color = this.color
        paint.style = Paint.Style.FILL
        val edge = x + dir * bar
        drawBoxSlice(
            canvas,
            paint,
            area,
            Math.min(x, edge).toFloat(),
            top.toFloat(),
            Math.max(x, edge).toFloat(),
            bottom.toFloat(),
            marked.startsOn(this, start),
            marked.endsOn(this, end),
            bar / 2f,
        )
        paint.color = color
        paint.style = style
    }
}

/**
 * A list item's margin, with its dot or number on the item's first line: numbers right-aligned in their column, dots
 * filled at the top level and rings inside another list, as in current Discord.
 */
internal class ListBulletSpan(
    private val owner: ListLineNode,
    private val prefs: SettingsAPI,
    private val themeDot: Int,
) : LeadingMarginSpan {
    override fun getLeadingMargin(first: Boolean): Int = owner.group.offset + owner.group.margin

    override fun drawLeadingMargin(
        canvas: Canvas,
        paint: Paint,
        x: Int,
        dir: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence,
        start: Int,
        end: Int,
        first: Boolean,
        layout: Layout,
    ) {
        // Only on the item's first line.
        val marked = text as? Spanned ?: return
        if (start != marked.getSpanStart(this)) return
        val group = owner.group
        val columnEnd = group.offset + group.markerColumn
        val color = paint.color
        val style = paint.style
        val stroke = paint.strokeWidth
        val align = paint.textAlign
        try {
            val number = owner.marker
            if (number != null) {
                // The message's own paint and color.
                paint.style = Paint.Style.FILL
                paint.textAlign = Paint.Align.LEFT
                val textX = if (dir < 0) x - columnEnd.toFloat() else x + columnEnd - paint.measureText(number)
                canvas.drawText(number, textX, baseline.toFloat(), paint)
            } else {
                val radius = group.dotRadius
                paint.color = MarkdownLook.bullets.custom(prefs) ?: themeDot
                paint.style = if (group.nesting > 0) Paint.Style.STROKE else Paint.Style.FILL
                paint.strokeWidth = group.ringWidth
                val fm = paint.fontMetrics
                val centerX = x + dir * (columnEnd - radius)
                canvas.drawCircle(centerX, baseline + (fm.ascent + fm.descent) / 2f, radius, paint)
            }
        } finally {
            paint.color = color
            paint.style = style
            paint.strokeWidth = stroke
            paint.textAlign = align
        }
    }
}

/**
 * A code block's box, drawn by each line for its own slice, unlike Discord's: it still shows when other text shares
 * its last line (like "(edited)") or only some of its lines are on screen.
 */
internal class CodeBoxSpan(
    private val fill: Int,
    private val edgeColor: Int,
    private val edgeWidth: Float,
    private val corner: Float,
    /** How far quotes and list items around the block push it in: line backgrounds start at the line's edge. */
    private val margin: Int,
    /** Drawn in the box's top right corner when the block can be copied (tapping it copies), with bounds set. */
    val copyIcon: Drawable? = null,
    /** The icon's distance from the box's top and right edges. */
    val iconInset: Int = 0,
    /** What tapping the icon copies ([CodeCopyTouch]). */
    val copyText: String? = null,
) : LineBackgroundSpan {
    private val area = RectF()
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun drawBackground(
        canvas: Canvas,
        textPaint: Paint,
        left: Int,
        right: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence,
        start: Int,
        end: Int,
        lineNumber: Int,
    ) {
        val marked = text as? Spanned ?: return
        val isFirst = marked.startsOn(this, start)
        val isLast = marked.endsOn(this, end)
        val boxLeft = (left + margin).toFloat()
        brush.style = Paint.Style.FILL
        brush.color = fill
        drawBoxSlice(canvas, brush, area, boxLeft, top.toFloat(), right.toFloat(), bottom.toFloat(), isFirst, isLast, corner)
        if (edgeColor ushr 24 != 0) {
            brush.style = Paint.Style.STROKE
            brush.color = edgeColor
            brush.strokeWidth = edgeWidth
            drawBoxSlice(canvas, brush, area, boxLeft, top.toFloat(), right.toFloat(), bottom.toFloat(), isFirst, isLast, corner)
        }
        val icon = copyIcon ?: return
        if (!isFirst) return
        canvas.save()
        canvas.translate((right - iconInset - icon.bounds.width()).toFloat(), (top + iconInset).toFloat())
        icon.draw(canvas)
        canvas.restore()
    }
}

/** Text scaled by a [SizeOption], read each time it's measured, so a new size shows without parsing again. */
internal class ScaledTextSpan(private val prefs: SettingsAPI, private val size: SizeOption) : MetricAffectingSpan() {
    override fun updateMeasureState(textPaint: TextPaint) = scale(textPaint)

    override fun updateDrawState(textPaint: TextPaint) = scale(textPaint)

    private fun scale(textPaint: TextPaint) {
        textPaint.textSize = textPaint.textSize * size.read(prefs)
    }
}

/** A heading's custom color, read when drawn; the theme's color while none is set. */
internal class HeadingTintSpan(private val prefs: SettingsAPI, private val option: ColorOption) :
    CharacterStyle(),
    UpdateAppearance {
    override fun updateDrawState(textPaint: TextPaint) {
        val custom = option.custom(prefs) ?: return
        textPaint.color = custom
    }
}
