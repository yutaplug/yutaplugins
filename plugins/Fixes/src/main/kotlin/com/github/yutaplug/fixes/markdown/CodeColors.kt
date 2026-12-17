package com.github.yutaplug.fixes.markdown

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TextAppearanceSpan
import android.text.style.UnderlineSpan
import androidx.core.graphics.ColorUtils
import com.discord.simpleast.code.CodeNode
import com.discord.simpleast.core.node.StyleNode
import com.discord.utilities.textprocessing.node.BasicRenderContext
import com.github.yutaplug.fixes.ThemeUi
import java.util.regex.Pattern

/**
 * Colors for the code block languages 126.21 can't highlight, as Discord's web app shows them: `ansi` (escape codes
 * for colors, bold and underline) and `diff`/`patch` (added, removed and header lines). JSON and Go too
 * ([CodeWords]), in the colors 126.21 gives the languages it knows.
 */
internal object CodeColors {
    private val escapeCode = Pattern.compile("\u001B\\[([0-9;]*)m")

    /** The 8 ANSI colors, for light themes, then darker and darker ones. */
    private val ansiColors = arrayOf(
        argb(0xFF000000, 0xFFE75858, 0xFF399B5D, 0xFFC07600, 0xFF3789EA, 0xFFE444BB, 0xFF0098A3, 0xFFB6B7BC),
        argb(0xFF000000, 0xFFEC6361, 0xFF45A366, 0xFFCE8100, 0xFF4591EC, 0xFFF549C9, 0xFF049FAA, 0xFFB6B7BC),
        argb(0xFF000000, 0xFFDE464A, 0xFF1B8D4D, 0xFFA56100, 0xFF1A7CE6, 0xFFD53FAE, 0xFF008995, 0xFFB6B7BC),
        argb(0xFF000000, 0xFFD22D39, 0xFF008043, 0xFFA56100, 0xFF006DD4, 0xFFBC3699, 0xFF007C87, 0xFFB6B7BC),
    )

    private fun argb(vararg colors: Long) = IntArray(colors.size).also {
        var index = 0
        while (index < colors.size) {
            it[index] = colors[index].toInt()
            index++
        }
    }

    /** Diff colors (added, removed, hunk header, file header) for light, dark and midnight themes. */
    private val diffLight = intArrayOf(hsl(150.316f, 1f, 0.18627f), hsl(354.803f, 0.67196f, 0.37059f), hsl(31.765f, 1f, 0.26667f), hsl(234f, 0.04545f, 0.43137f))
    private val diffDark = intArrayOf(hsl(136.901f, 0.53383f, 0.73922f), hsl(3.429f, 1f, 0.86275f), hsl(38.844f, 1f, 0.66078f), hsl(240f, 0.0411f, 0.71373f))
    private val diffMidnight = intArrayOf(hsl(139.31f, 0.361f, 0.52745f), hsl(1.385f, 0.87838f, 0.7098f), hsl(38.455f, 1f, 0.43137f), hsl(233.333f, 0.0393f, 0.55098f))
    private val addedBackground = ColorUtils.setAlphaComponent(hsl(151.128f, 1f, 0.26078f), 31)
    private val removedBackground = ColorUtils.setAlphaComponent(hsl(355.636f, 0.64706f, 0.5f), 31)

    private val hunkHeader = Pattern.compile("^(?:@@ +-\\d+,\\d+ +\\+\\d+,\\d+ +@@|\\*\\*\\* +\\d+,\\d+ +\\*\\*\\*\\*$|--- +\\d+,\\d+ +----$)")
    private val fileHeader = Pattern.compile("^(?:index|-{3}|\\*{3} |\\+{3}|diff --git|\\*{15}$)")
    private val trailingComment = Pattern.compile("Index: |={3,}")

    private fun hsl(hue: Float, saturation: Float, lightness: Float) = ColorUtils.HSLToColor(floatArrayOf(hue, saturation, lightness))

    /** Draws [code] if it's one of these languages; false leaves it to Discord. */
    fun render(code: CodeNode<BasicRenderContext>, builder: SpannableStringBuilder, context: BasicRenderContext): Boolean {
        when (code.a?.lowercase()) {
            "ansi" -> ansi(code, builder, context)
            "diff", "patch" -> diff(code, builder, context)
            else -> {
                val words = CodeWords.find(code.a, code.content) ?: return false
                words(code, words, builder, context)
            }
        }
        return true
    }

    /** 0 for light themes, up to 3 for the darkest, from the code block's own background. */
    private fun darkness(context: Context): Int {
        val background = ThemeUi.color(context, "theme_chat_code", Color.rgb(47, 49, 54))
        val brightness = (299 * Color.red(background) + 587 * Color.green(background) + 114 * Color.blue(background)) / 1000
        return when {
            brightness > 150 -> 0
            brightness >= 47 -> 1
            brightness >= 28 -> 2
            else -> 3
        }
    }

    /** Discord's own spans for the code block's text (its font and color), over [codeStart] to the end. */
    private fun baseStyle(code: CodeNode<BasicRenderContext>, builder: SpannableStringBuilder, context: BasicRenderContext, codeStart: Int) {
        for (span in code.b.get(context)) builder.setSpan(span, codeStart, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun words(
        code: CodeNode<BasicRenderContext>,
        words: List<CodeWord>,
        builder: SpannableStringBuilder,
        context: BasicRenderContext,
    ) {
        val codeStart = builder.length
        builder.append(code.content)
        if (builder.length == codeStart) return
        baseStyle(code, builder, context, codeStart)
        // Each color is read from the theme once per block.
        val colors = HashMap<CodePart, Int?>()
        for (word in words) {
            val color = colors.getOrPut(word.part) { colorOf(word.part, context) } ?: continue
            builder.setSpan(
                ForegroundColorSpan(color),
                codeStart + word.start,
                codeStart + word.end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }

    /** The color Discord's own highlighting gives [part], from the styles its code block rule uses. */
    private fun colorOf(part: CodePart, context: BasicRenderContext): Int? {
        val style: StyleNode.a<BasicRenderContext> = when (part) {
            CodePart.COMMENT -> style(2)
            CodePart.LITERAL -> style(3)
            CodePart.KEYWORD -> style(4)
            CodePart.TYPE -> style(6)
            CodePart.FUNCTION -> style(7)
        }
        for (span in style.get(context)) {
            if (span is TextAppearanceSpan) return span.textColor?.defaultColor
        }
        return null
    }

    @Suppress("UNCHECKED_CAST")
    private fun style(number: Int): StyleNode.a<BasicRenderContext> =
        Class.forName("com.discord.utilities.textprocessing.Rules\$createCodeBlockRule\$codeStyleProviders\$$number")
            .getField("INSTANCE").get(null) as StyleNode.a<BasicRenderContext>

    private fun ansi(code: CodeNode<BasicRenderContext>, builder: SpannableStringBuilder, context: BasicRenderContext) {
        val colors = ansiColors[darkness(context.context)]
        val raw = code.content
        val codeStart = builder.length
        var foreground = 0
        var background = 0
        var bold = false
        var underline = false
        var copied = 0
        // Each run of text, with the style it had: start, end, foreground, background, bold | underline.
        val runs = ArrayList<IntArray>()
        val codes = escapeCode.matcher(raw)
        fun copyUpTo(index: Int) {
            if (index <= copied) return
            val from = builder.length
            builder.append(raw, copied, index)
            val flags = (if (bold) 1 else 0) or (if (underline) 2 else 0)
            if (foreground != 0 || background != 0 || flags != 0) {
                runs.add(intArrayOf(from, builder.length, foreground, background, flags))
            }
        }
        while (codes.find()) {
            copyUpTo(codes.start())
            copied = codes.end()
            for (part in (codes.group(1) ?: "").split(';')) {
                when (val value = if (part.isEmpty()) 0 else part.toIntOrNull() ?: -1) {
                    0 -> {
                        foreground = 0
                        background = 0
                        bold = false
                        underline = false
                    }
                    1 -> bold = true
                    4 -> underline = true
                    22 -> bold = false
                    24 -> underline = false
                    39 -> foreground = 0
                    49 -> background = 0
                    else -> when {
                        value >= 30 && value <= 37 -> foreground = colors[value - 30]
                        value >= 40 && value <= 47 -> background = colors[value - 40]
                    }
                }
            }
        }
        copyUpTo(raw.length)
        if (builder.length == codeStart) return
        baseStyle(code, builder, context, codeStart)
        for (run in runs) {
            val from = run[0]
            val to = run[1]
            if (run[2] != 0) builder.setSpan(ForegroundColorSpan(run[2]), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (run[3] != 0) builder.setSpan(BackgroundColorSpan(run[3]), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (run[4] and 1 != 0) builder.setSpan(StyleSpan(Typeface.BOLD), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (run[4] and 2 != 0) builder.setSpan(UnderlineSpan(), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun diff(code: CodeNode<BasicRenderContext>, builder: SpannableStringBuilder, context: BasicRenderContext) {
        val raw = code.content
        val codeStart = builder.length
        builder.append(raw)
        if (builder.length == codeStart) return
        baseStyle(code, builder, context, codeStart)
        val colors = when (darkness(context.context)) {
            0 -> diffLight
            3 -> diffMidnight
            else -> diffDark
        }
        fun paint(from: Int, to: Int, color: Int, background: Int = 0) {
            if (to <= from) return
            builder.setSpan(ForegroundColorSpan(color), codeStart + from, codeStart + to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (background != 0) builder.setSpan(BackgroundColorSpan(background), codeStart + from, codeStart + to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        // Each line, by where it starts in the code.
        var at = 0
        for (text in raw.split('\n')) {
            val stop = at + text.length
            val hunk = hunkHeader.matcher(text)
            val comment = trailingComment.matcher(text)
            when {
                hunk.find() -> paint(at, at + hunk.end(), colors[2])
                fileHeader.matcher(text).find() -> paint(at, stop, colors[3])
                text.startsWith("+") || text.startsWith("!") -> paint(at, stop, colors[0], addedBackground)
                text.startsWith("-") -> paint(at, stop, colors[1], removedBackground)
                comment.find() -> paint(at + comment.start(), stop, colors[3])
            }
            at = stop + 1
        }
    }
}
