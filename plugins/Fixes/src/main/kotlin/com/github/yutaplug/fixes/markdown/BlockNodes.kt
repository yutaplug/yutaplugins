package com.github.yutaplug.fixes.markdown

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.View
import com.discord.utilities.drawable.DrawableCompat
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StyleSpan
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.discord.simpleast.code.CodeNode
import com.discord.utilities.spans.ClickableSpan
import com.discord.utilities.spans.VerticalPaddingSpan
import com.discord.utilities.textprocessing.MessageRenderContext
import com.discord.utilities.textprocessing.node.Spoilerable
import com.github.yutaplug.fixes.ThemeUi

/** Stands in for an empty block, so its spans still have a character to cover. */
private const val EMPTY = "​"

/**
 * The blocks being drawn on this thread, outermost first, by the margin each adds: a block inside others needs its
 * depth (see [blockSpanFlags]) and, for a code box, how far its text is pushed in.
 */
internal object Nesting {
    /** One thread's open blocks: how many, and their margins added up. */
    class Open {
        var count = 0
        var total = 0
    }

    private val open = ThreadLocal<Open>()

    fun here(): Open = open.get() ?: Open().also { open.set(it) }

    val depth: Int get() = here().count

    val margin: Int get() = here().total

    inline fun <T> inside(margin: Int, draw: () -> T): T {
        val blocks = here()
        blocks.count++
        blocks.total += margin
        try {
            return draw()
        } finally {
            blocks.count--
            blocks.total -= margin
        }
    }
}

/** Starts a new line unless the text already ends with one. */
internal fun SpannableStringBuilder.newLine() {
    if (isNotEmpty() && this[length - 1] != '\n') append('\n')
}

internal fun ChatNode.renderChildren(builder: SpannableStringBuilder, context: MessageRenderContext) {
    children?.forEach { it.render(builder, context) }
}

/** Sets a span made by [make] over [from]..[to], skipping links and mentions, which keep their own look. */
internal fun SpannableStringBuilder.setAroundLinks(from: Int, to: Int, make: () -> Any) {
    val links = getSpans(from, to, ClickableSpan::class.java).sortedBy { getSpanStart(it) }
    var from = from
    for (link in links) {
        val linkStart = Math.max(from, getSpanStart(link))
        if (linkStart > from) setSpan(make(), from, linkStart, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        from = Math.max(from, Math.min(to, getSpanEnd(link)))
    }
    if (from < to) setSpan(make(), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}

/** A quote: its lines arrive as one node, so they share one bar. */
internal class QuoteNode : ChatNode() {
    override fun render(builder: SpannableStringBuilder, context: MessageRenderContext) {
        val ctx = context.context
        val bar = Math.max(1, ThemeUi.dp(ctx, 3))
        val gap = ThemeUi.dp(ctx, 8)
        val depth = Nesting.depth
        builder.newLine()
        val from = builder.length
        Nesting.inside(bar + gap) { renderChildren(builder, context) }
        if (builder.length == from) builder.append(EMPTY)
        val color = ThemeUi.color(ctx, "theme_chat_block_quote_divider", Color.rgb(79, 84, 92))
        builder.setSpan(QuoteBarSpan(color, bar, gap), from, builder.length, blockSpanFlags(depth))
    }
}

/** A list line; [ListGroup.assign] gives it its [group] and, in a numbered list, its [label]. */
internal class ListLineNode(
    private val prefs: SettingsAPI,
    val level: Int,
    val number: Int?,
    private val endsLine: Boolean,
) : ChatNode() {
    lateinit var group: ListGroup
    var marker: String? = null

    override fun render(builder: SpannableStringBuilder, context: MessageRenderContext) {
        val ctx = context.context
        measure(group, ctx)
        val depth = Nesting.depth
        builder.newLine()
        val from = builder.length
        Nesting.inside(group.offset + group.margin) { renderChildren(builder, context) }
        if (builder.length == from) builder.append(EMPTY)
        if (endsLine) builder.newLine()
        val themeDot = ThemeUi.color(ctx, "primary_400", Color.LTGRAY)
        builder.setSpan(ListBulletSpan(this, prefs, themeDot), from, builder.length, blockSpanFlags(depth))
    }

    private companion object {
        @Volatile var messageFont: Typeface? = null

        /**
         * The marker column: a dot, or the widest number in the list (with some room, in case the chat font is wider
         * than this guess; the numbers themselves are drawn with the message's own paint). A list inside another
         * starts where its parent item's text does.
         */
        fun measure(group: ListGroup, context: Context) {
            if (group.measured) return
            group.parent?.let { measure(it, context) }
            group.dotRadius = Math.max(1, ThemeUi.dp(context, 2)).toFloat()
            group.ringWidth = Math.max(1, ThemeUi.dp(context, 1)).toFloat()
            val lead = ThemeUi.dp(context, 2)
            val column = if (group.numbered) {
                val paint = numberPaint(context)
                var widest = 0f
                for (label in group.numbers) widest = Math.max(widest, paint.measureText(label))
                Math.ceil(widest * 1.1).toInt()
            } else {
                (group.dotRadius * 2).toInt()
            }
            group.markerColumn = lead + column
            group.margin = group.markerColumn + ThemeUi.dp(context, 6)
            group.offset = group.parent?.let { it.offset + it.margin } ?: 0
            group.measured = true
        }

        /** Discord's chat text (Whitney at 16sp), only to size the number column. */
        fun numberPaint(context: Context) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            // Message text is 16sp.
            textSize = 16f * context.resources.displayMetrics.scaledDensity
            val loaded = messageFont ?: try {
                val whitney = Utils.getResId("whitney_medium", "font")
                if (whitney == 0) null else ResourcesCompat.getFont(context, whitney)?.also { messageFont = it }
            } catch (_: Throwable) {
                null
            }
            if (loaded != null) typeface = loaded
        }
    }
}

/** `#`, `##` and `###` headings ([level] 1 to 3) and `-#` subtext (level 0). */
internal class TitleNode(
    private val prefs: SettingsAPI,
    private val rank: Int,
    private val endsLine: Boolean,
) : ChatNode() {
    override fun render(builder: SpannableStringBuilder, context: MessageRenderContext) {
        builder.newLine()
        val from = builder.length
        renderChildren(builder, context)
        val to = builder.length
        if (to > from) {
            if (rank == 0) {
                builder.setSpan(ScaledTextSpan(prefs, MarkdownLook.subtext), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val muted = ThemeUi.color(context.context, "colorTextMuted", Color.GRAY)
                builder.setAroundLinks(from, to) { ForegroundColorSpan(muted) }
            } else {
                val size = MarkdownLook.sizes[rank - 1]
                builder.setSpan(ScaledTextSpan(prefs, size), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                builder.setSpan(StyleSpan(Typeface.BOLD), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val color = MarkdownLook.headingColors[rank - 1]
                builder.setAroundLinks(from, to) { HeadingTintSpan(prefs, color) }
            }
        }
        if (endsLine) builder.newLine()
    }
}

/**
 * A fenced code block as a box on lines of its own, around the [CodeNode] Discord's rule made, so syntax highlighting
 * (and [CodeColors]) still apply. In a hidden spoiler, the box takes the spoiler's color.
 */
internal class CodeBoxNode(code: CodeNode<MessageRenderContext>) :
    ChatNode(),
    Spoilerable {
    private var shown = true

    init {
        addChild(code)
    }

    override fun isRevealed() = shown

    override fun setRevealed(revealed: Boolean) {
        shown = revealed
    }

    override fun render(builder: SpannableStringBuilder, context: MessageRenderContext) {
        val ctx = context.context
        val depth = Nesting.depth
        val margin = Nesting.margin
        builder.newLine()
        val from = builder.length
        renderChildren(builder, context)
        val code = builder.substring(from).trimEnd('\n')
        if (builder.length == from) builder.append(EMPTY)
        // What follows starts below the box; Discord's renderer drops the line break at the very end.
        builder.newLine()
        val to = builder.length
        val fill = if (shown) ThemeUi.color(ctx, "theme_chat_code", Color.rgb(47, 49, 54)) else context.spoilerColorRes
        val border = ThemeUi.color(ctx, "theme_chat_codeblock_border", Color.TRANSPARENT)
        val inner = ThemeUi.dp(ctx, 5)
        // A hidden spoiler's tap reveals it, so only a shown block copies.
        val copyable = shown && code.isNotEmpty()
        val icon = if (copyable) copyIcon(ctx) else null
        builder.setSpan(
            CodeBoxSpan(
                fill,
                border,
                Math.max(1, ThemeUi.dp(ctx, 1)).toFloat(),
                ThemeUi.dp(ctx, 4).toFloat(),
                margin,
                icon,
                ThemeUi.dp(ctx, 6),
                if (copyable) code else null,
            ),
            from,
            to,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        if (copyable) builder.setSpan(copyTap(code), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        builder.setSpan(LeadingMarginSpan.Standard(ThemeUi.dp(ctx, 6)), from, to, blockSpanFlags(depth))
        builder.setSpan(VerticalPaddingSpan(inner, inner), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** Discord's copy icon, in the color of its icon buttons, sized for a corner of a code block. */
private fun copyIcon(context: Context): Drawable? {
    val res = Utils.getResId("ic_copy_24dp", "drawable")
    if (res == 0) return null
    val tint = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
    val icon = DrawableCompat.getDrawable(context, res, tint) ?: return null
    val size = ThemeUi.dp(context, 16)
    icon.setBounds(0, 0, size, size)
    return icon
}

/**
 * Tapping a code block copies its code, as the copy button on newer Discord's code blocks does. Holding it still
 * opens the message's menu: this span takes the touch from the message row, so the hold is passed on to it.
 */
private fun copyTap(code: String) = ClickableSpan(
    null,
    false,
    { view ->
        var parent = view.parent
        while (parent is View) {
            if (parent.isLongClickable) {
                parent.performLongClick()
                break
            }
            parent = parent.parent
        }
        kotlin.Unit.a
    },
    { view ->
        b.a.d.m.c(view.context, code, 0, 4)
        kotlin.Unit.a
    },
)

/** A hex color code, bold in its own color on a faint background of it. */
internal class ColorCodeNode(private val text: String, private val color: Int) : ChatNode() {
    override fun render(builder: SpannableStringBuilder, context: MessageRenderContext) {
        val from = builder.length
        builder.append(text)
        val to = builder.length
        // Opaque, so a see-through code still reads; the background shows the transparency.
        val solid = color or (0xFF shl 24)
        builder.setSpan(ForegroundColorSpan(solid), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val faint = (Color.alpha(color) * 25 / 255) shl 24 or (color and 0xFFFFFF)
        builder.setSpan(BackgroundColorSpan(faint), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        builder.setSpan(StyleSpan(Typeface.BOLD), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}
