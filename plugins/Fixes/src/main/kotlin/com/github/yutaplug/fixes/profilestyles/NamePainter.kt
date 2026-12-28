package com.github.yutaplug.fixes.profilestyles

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.LineBackgroundSpan
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import android.view.Gravity
import android.widget.TextView
import androidx.core.graphics.ColorUtils

/**
 * How a name is drawn: a display name style (font and effect) or a role's gradient. Colors are opaque ARGB.
 * Built once per style object and shared by every row that shows it, so it holds no views.
 */
internal class NameLook(val fontId: Int, val effect: Int, val colors: IntArray) {
    val main get() = colors[0]

    /** Only the font, in the view's own color. */
    fun fontOnly() = if (fontId == 0) null else if (colors.isEmpty()) this else NameLook(fontId, 0, IntArray(0))

    companion object {
        // Display Name Effect ids (docs.discord.food).
        const val SOLID = 1
        const val GRADIENT = 2
        const val NEON = 3
        const val TOON = 4
        const val POP = 5
        const val GLOW = 6
        const val PRISM = 7
        const val GUMMY = 8

        /** Not a Discord id: a role's colors, left to right. */
        const val ROLE = -1
    }
}

/** A name inside a longer text, from [start] to [end], and how it's drawn. */
internal class NamePart(val start: Int, val end: Int, val look: NameLook)

/** A text's names, as kept on its view. */
private class NameParts(val list: List<NamePart>)

/**
 * Draws [NameLook]s on Discord's own name views, so they keep their size, ellipsis and click handling.
 *
 * Everything is a span on the name's text ([StyleSpan]: font, letter spacing, color or gradient, glow or drop
 * shadow), never a change to the view. Discord sets each name's text again whenever it shows a row, a title or a
 * profile, which drops the spans with the old name, so a look can't stay on a reused row or carry over to another
 * name: an earlier version changed the views' typeface and colors and had to undo them, and some survived (fonts
 * on other people's names, even on the channel title). Of the desktop app's
 * strokes only neon's is drawn, and its animations aren't.
 */
internal object NamePainter {
    private val tagKey get() = TagKeys.painted

    /** Measures names for gradients; main thread only, like every caller. */
    private val measure = TextPaint()

    /** See [paintAt]; main thread only too. */
    private val sized = TextPaint()

    fun paint(view: TextView, look: NameLook?) {
        val text = view.text ?: return
        val stripped = stripped(text)
        if (look == null) {
            if (view.getTag(tagKey) != null) view.setTag(tagKey, null)
            if (stripped !== text) view.setText(stripped, TextView.BufferType.SPANNABLE)
            return
        }
        // Kept for [repaint], when a font arrives; holds no view.
        view.setTag(tagKey, look)
        view.setText(styled(view, stripped, look), TextView.BufferType.SPANNABLE)
    }

    /** Draws the names in a longer text in their fonts. The rest of the text, and the names' colors, stay. */
    fun paintParts(view: TextView, parts: List<NamePart>) {
        if (parts.isEmpty()) {
            paint(view, null)
            return
        }
        val text = SpannableString(stripped(view.text ?: return))
        view.setTag(tagKey, NameParts(parts))
        for (part in parts) {
            if (part.end > text.length) continue
            val font = fontOf(view, part.look, paintAt(view, text, part.start)) ?: continue
            text.setSpan(StyleSpan(font), part.start, part.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        view.setText(text, TextView.BufferType.SPANNABLE)
    }

    /** Draws a view again with its look, e.g. once its font has downloaded. */
    fun repaint(view: TextView) {
        val drawn = view.getTag(tagKey)
        if (drawn is NameParts) {
            paintParts(view, drawn.list)
            return
        }
        val look = drawn as? NameLook ?: return
        paint(view, look)
        if (view.id == ReplyIndent.nameId) ReplyIndent.fit(view)
    }

    /** [text] without this painter's spans; the same object when it has none. */
    private fun stripped(text: CharSequence): CharSequence {
        if (text !is Spanned) return text
        val spans = text.getSpans(0, text.length, StyleSpan::class.java)
        if (spans.isEmpty()) return text
        val copy = SpannableString(text)
        for (span in spans) copy.removeSpan(span)
        for (span in copy.getSpans(0, copy.length, NeonSpan::class.java)) copy.removeSpan(span)
        return copy
    }

    /**
     * [view]'s paint at the size its text is really drawn at from [start] on. A profile's name has its size as a span,
     * which wins over the view's own: that one is smaller with a plugin like BetterFontScale or a small font scale, and
     * lines made for it are squashed into each other. Shared, so only good until the next call.
     */
    private fun paintAt(view: TextView, text: Spanned, start: Int): TextPaint {
        sized.set(view.paint)
        for (span in text.getSpans(start, start + 1, AbsoluteSizeSpan::class.java)) span.updateMeasureState(sized)
        return sized
    }

    /** The look's font for [view], or null when it has none or it's still downloading ([repaint] follows then). */
    private fun fontOf(view: TextView, look: NameLook, paint: TextPaint): FontFit? {
        val face = (if (look.fontId != 0 && StyleFonts.has(look.fontId)) StyleFonts.get(look.fontId, view) else null) ?: return null
        return FontFit(face, StyleFonts.letterSpacing(look.fontId), StyleFonts.sizeScale(look.fontId), paint.fontMetricsInt)
    }

    private fun styled(view: TextView, text: CharSequence, look: NameLook): CharSequence {
        val result = SpannableString(text)
        if (result.isEmpty()) return result
        val paint = paintAt(view, result, 0)
        val font = fontOf(view, look, paint)
        val colors = look.colors
        if (colors.isEmpty()) {
            // Only a font: Discord's color stays.
            if (font != null) result.setSpan(StyleSpan(font), 0, result.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return result
        }
        if (look.effect == NameLook.GUMMY && colors.size > 1) {
            // A pattern, not a gradient: each letter in the next color, spaces skipped.
            var index = 0
            var letter = 0
            while (index < result.length) {
                val next = index + Character.charCount(Character.codePointAt(result, index))
                val color = if (Character.isWhitespace(result[index])) colors[0] else colors[letter++ % colors.size]
                result.setSpan(StyleSpan(font, color), index, next, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                index = next
            }
            return result
        }
        if (look.effect == NameLook.NEON) {
            val centered = view.gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.CENTER_HORIZONTAL ||
                view.textAlignment == TextView.TEXT_ALIGNMENT_CENTER
            val neon = NeonSpan(TextPaint(paint), font, look.main, view.resources.displayMetrics.density, centered)
            result.setSpan(neon, 0, result.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        result.setSpan(effectSpan(view, paint, result, look, font), 0, result.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return result
    }

    private fun effectSpan(view: TextView, paint: TextPaint, text: CharSequence, look: NameLook, font: FontFit?): StyleSpan {
        val colors = look.colors
        val size = paint.textSize
        measure.set(paint)
        font?.applyTo(measure)
        val width = Math.max(1f, measure.measureText(text, 0, text.length))
        val height = Math.max(1f, view.lineHeight * size / view.textSize)
        val density = view.resources.displayMetrics.density
        val span = StyleSpan(font, Color.WHITE)
        when (look.effect) {
            NameLook.ROLE, NameLook.PRISM ->
                if (colors.size > 1) span.shader = horizontal(width, colors) else span.color = look.main
            NameLook.GRADIENT, NameLook.GLOW ->
                if (colors.size > 1) {
                    span.shader = LinearGradient(0f, 0f, width, height, colors, null, Shader.TileMode.CLAMP)
                } else {
                    span.color = look.main
                }
            // White letters. What glows around them is [NeonSpan]'s.
            NameLook.NEON -> {}
            NameLook.TOON -> {
                // A light top fading into the color, with a dark edge underneath.
                span.shader = LinearGradient(
                    0f, 0f, 0f, height,
                    intArrayOf(mix(look.main, Color.WHITE, 0.55f), look.main, look.main),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP,
                )
                span.shadowRadius = 1f
                span.shadowY = Math.max(1f, 0.04f * size)
                span.shadowColor = mix(look.main, Color.BLACK, 0.6f)
            }
            NameLook.POP -> {
                // White letters on a drop shadow in the color.
                span.shadowRadius = 1f
                span.shadowY = 0.08f * size + density
                span.shadowColor = look.main
            }
            else -> span.color = look.main
        }
        return span
    }

    /**
     * A style font as Discord draws it: its letter spacing, its size relative to the text ([scale]: some of Discord's
     * copies are drawn smaller than the public files), and the line height of the view's own font at the text's
     * size ([line]). Discord
     * gives every style font gg sans's ascent and descent, so a styled name takes no more height than a plain one;
     * the public files keep their own, some much taller, which pushed what's under the name down.
     */
    private class FontFit(
        private val face: Typeface,
        private val spacing: Float,
        private val scale: Float,
        val line: Paint.FontMetricsInt,
    ) {
        fun applyTo(paint: TextPaint) {
            paint.typeface = face
            // Set by a bold span under this one (names in system messages): these fonts have their own weight.
            paint.isFakeBoldText = false
            if (spacing != 0f) paint.letterSpacing = paint.letterSpacing + spacing
            if (scale != 1f) paint.textSize = paint.textSize * scale
        }
    }

    /**
     * A name's font, spacing and colors, drawn over the view's own paint for its text only. A null [font] keeps the
     * view's font (and its line height), and a null [color] its color.
     */
    private class StyleSpan(private val font: FontFit?, var color: Int? = null) :
        MetricAffectingSpan(),
        LineHeightSpan {
        var shader: Shader? = null
        var shadowRadius = 0f
        var shadowY = 0f
        var shadowColor = 0

        override fun updateMeasureState(paint: TextPaint) {
            font?.applyTo(paint)
        }

        /** The line keeps the view's own font's height, however tall the style font's ascent and descent are. */
        override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, lineHeight: Int, fm: Paint.FontMetricsInt) {
            val line = font?.line ?: return
            fm.ascent = Math.max(fm.ascent, line.ascent)
            fm.top = Math.max(fm.top, line.top)
            fm.descent = Math.min(fm.descent, line.descent)
            fm.bottom = Math.min(fm.bottom, line.bottom)
        }

        override fun updateDrawState(paint: TextPaint) {
            updateMeasureState(paint)
            color?.let { paint.color = it }
            if (shader != null) paint.shader = shader
            if (shadowColor != 0) paint.setShadowLayer(shadowRadius, 0f, shadowY, shadowColor)
        }
    }

    /**
     * What a neon name has behind its letters: an outline in a stronger shade of the color, and the glow around it (sizes
     * and shade from the web app). Android draws it before the text, so the letters keep their shape. [paint] is this
     * span's own, at the text's size.
     */
    private class NeonSpan(
        private val paint: TextPaint,
        font: FontFit?,
        color: Int,
        density: Float,
        private val centered: Boolean,
    ) : LineBackgroundSpan {
        init {
            val size = paint.textSize
            font?.applyTo(paint)
            paint.shader = null
            paint.color = outlineOf(color)
            paint.style = Paint.Style.FILL_AND_STROKE
            paint.strokeWidth = density + 0.04f * size
            paint.strokeJoin = Paint.Join.ROUND
            paint.setShadowLayer(glowRadius(density, size), 0f, 0f, color)
        }

        override fun drawBackground(
            canvas: Canvas,
            viewPaint: Paint,
            left: Int,
            right: Int,
            top: Int,
            baseline: Int,
            bottom: Int,
            text: CharSequence,
            start: Int,
            end: Int,
            line: Int,
        ) {
            if (end <= start) return
            val width = paint.measureText(text, start, end)
            val x = when {
                centered -> (left + right - width) / 2f
                TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(text, start, end - start) -> right - width
                else -> left.toFloat()
            }
            canvas.drawText(text, start, end, x, baseline.toFloat(), paint)
        }

        /** The color a little more saturated and lighter, but no lighter than 60% (HSL). */
        private fun outlineOf(color: Int): Int {
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(color, hsl)
            hsl[1] = Math.min(1f, hsl[1] * 1.2f)
            hsl[2] = Math.min(0.6f, hsl[2] + 0.1f)
            return ColorUtils.HSLToColor(hsl)
        }
    }

    /** How far a neon name's glow is blurred, at a text size in px. */
    fun glowRadius(density: Float, size: Float) = 4f * density + 0.12f * size

    private fun horizontal(width: Float, colors: IntArray) =
        LinearGradient(0f, 0f, width, 0f, colors, null, Shader.TileMode.CLAMP)

    /** [from] moved [amount] (0 to 1) of the way to [to]. */
    fun mix(from: Int, to: Int, amount: Float): Int {
        val keep = 1f - amount
        return Color.rgb(
            (Color.red(from) * keep + Color.red(to) * amount).toInt(),
            (Color.green(from) * keep + Color.green(to) * amount).toInt(),
            (Color.blue(from) * keep + Color.blue(to) * amount).toInt(),
        )
    }
}
