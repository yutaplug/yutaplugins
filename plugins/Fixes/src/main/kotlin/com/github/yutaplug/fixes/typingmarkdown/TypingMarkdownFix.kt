package com.github.yutaplug.fixes.typingmarkdown

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.LineBackgroundSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.widget.EditText
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.input.autocomplete.InputAutocomplete
import com.discord.widgets.chat.input.autocomplete.ViewState
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Markdown shown as you type, as Discord shows it on desktop: in the chat box, **bold** is bold, *italic* italic, code
 * in code font on its box color, spoilers on their dark color, headings bigger, and the syntax characters faded. The
 * message sent is the same text; only how it looks in the box changes. See [TypedMarkdown] for what's recognized.
 */
internal class TypingMarkdownFix :
    Fix(
        "TypingMarkdown",
        "Markdown while typing",
        "Shows Markdown in the chat box as you type, like Discord on desktop: bold, italics, underline, " +
            "strikethrough, code, spoilers, headings and links, with the formatting characters faded.",
    ) {
    override val alsoReplaces get() = listOf("BetterMarkdown")

    /** Every span this fix sets, so it only ever removes its own. */
    private interface Ours

    private class Bold : StyleSpan(Typeface.BOLD), Ours
    private class Italic : StyleSpan(Typeface.ITALIC), Ours
    private class Underline : UnderlineSpan(), Ours
    private class Strike : StrikethroughSpan(), Ours
    private class Mono : TypefaceSpan("monospace"), Ours
    /**
     * A code or spoiler box. Drawn as a line background, which Android draws before the selection highlight and the
     * cursor: a `BackgroundColorSpan` is drawn with the text, after them, so its opaque box hid both inside code.
     * Each line it covers gets a box from where it starts on that line to where it ends, measured on the box's own
     * layout (held weakly), so spans that change widths, like the code font, are measured right.
     */
    private class Shade(private val color: Int, box: EditText) : LineBackgroundSpan, Ours {
        private val boxRef = WeakReference(box)

        override fun drawBackground(
            canvas: Canvas,
            paint: Paint,
            left: Int,
            right: Int,
            top: Int,
            baseline: Int,
            bottom: Int,
            text: CharSequence,
            lineStart: Int,
            lineEnd: Int,
            lineNumber: Int,
        ) {
            val spanned = text as? Spanned ?: return
            val layout = boxRef.get()?.layout ?: return
            val from = Math.max(spanned.getSpanStart(this), lineStart)
            // A line's end includes its line break, which has no box.
            var visibleEnd = lineEnd
            if (visibleEnd > lineStart && text[visibleEnd - 1] == '\n') visibleEnd--
            val to = Math.min(spanned.getSpanEnd(this), visibleEnd)
            if (to <= from || lineNumber >= layout.lineCount) return
            val x1 = layout.getPrimaryHorizontal(from)
            // At the line's end the next offset can be on the next line, so the line's own right edge is used.
            val x2 = if (to >= visibleEnd) layout.getLineRight(lineNumber) else layout.getPrimaryHorizontal(to)
            val old = paint.color
            paint.color = color
            canvas.drawRect(Math.min(x1, x2), top.toFloat(), Math.max(x1, x2), bottom.toFloat(), paint)
            paint.color = old
        }
    }
    private class Tint(color: Int) : ForegroundColorSpan(color), Ours
    private class Size(scale: Float) : RelativeSizeSpan(scale), Ours

    private val watching = WeakHashMap<EditText, TextWatcher>()

    override fun start(context: Context) {
        val editTextField = InputAutocomplete::class.java.getDeclaredField("editText").apply { isAccessible = true }
        patcher.patch(
            InputAutocomplete::class.java.getDeclaredMethod("configureUI", ViewState::class.java),
            Hook { call ->
                val box = editTextField.get(call.thisObject) as? EditText ?: return@Hook
                if (watching.containsKey(box)) return@Hook
                // The watcher is the map's value, so it mustn't hold its box: that kept every chat box ever made alive.
                val boxRef = WeakReference(box)
                val watcher = object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

                    override fun afterTextChanged(s: Editable?) {
                        val shown = boxRef.get()
                        if (s != null && shown != null) restyle(shown, s)
                    }
                }
                box.addTextChangedListener(watcher)
                watching[box] = watcher
                box.text?.let { restyle(box, it) }
            },
        )
    }

    override fun stop(context: Context) {
        for (box in ArrayList(watching.keys)) {
            val watcher = watching[box] ?: continue
            box.removeTextChangedListener(watcher)
            box.text?.let { clear(it) }
        }
        watching.clear()
    }

    private fun clear(text: Editable) {
        for (span in text.getSpans(0, text.length, Ours::class.java)) text.removeSpan(span)
    }

    /** Takes this fix's look off [text] and puts it back for what it says now. */
    private fun restyle(box: EditText, text: Editable) {
        clear(text)
        val marks = try {
            TypedMarkdown.find(text.toString())
        } catch (e: Throwable) {
            logger.error("Could not read the Markdown being typed", e)
            return
        }
        if (marks.isEmpty()) return
        val ctx = box.context
        val faded = (box.currentTextColor and 0xFFFFFF) or (0x70 shl 24)
        val codeBox = ThemeUi.color(ctx, "theme_chat_code", Color.argb(60, 128, 128, 128))
        val spoilerBox = ThemeUi.color(ctx, "theme_chat_spoiler_bg", Color.argb(90, 0, 0, 0))
        val muted = ThemeUi.color(ctx, "colorTextMuted", Color.GRAY)
        val link = ThemeUi.color(ctx, "colorTextLink", Color.rgb(0, 168, 252))
        for (mark in marks) {
            if (mark.end <= mark.start) continue
            val looks: Array<Ours> = when (mark.style) {
                TypedMarkdown.Style.BOLD -> arrayOf(Bold())
                TypedMarkdown.Style.ITALIC -> arrayOf(Italic())
                TypedMarkdown.Style.UNDERLINE -> arrayOf(Underline())
                TypedMarkdown.Style.STRIKE -> arrayOf(Strike())
                TypedMarkdown.Style.SPOILER -> arrayOf(Shade(spoilerBox, box))
                // The size Discord gives code in sent messages, inline and in blocks.
                TypedMarkdown.Style.CODE -> arrayOf(Mono(), Size(0.85f), Shade(codeBox, box))
                TypedMarkdown.Style.SYNTAX -> arrayOf(Tint(faded))
                TypedMarkdown.Style.HEADING_1 -> arrayOf(Bold(), Size(1.25f))
                TypedMarkdown.Style.HEADING_2 -> arrayOf(Bold(), Size(1.15f))
                TypedMarkdown.Style.HEADING_3 -> arrayOf(Bold())
                TypedMarkdown.Style.SUBTEXT -> arrayOf(Size(0.85f), Tint(muted))
                TypedMarkdown.Style.LINK -> arrayOf(Tint(link))
                else -> emptyArray()
            }
            for (look in looks) text.setSpan(look, mark.start, mark.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
