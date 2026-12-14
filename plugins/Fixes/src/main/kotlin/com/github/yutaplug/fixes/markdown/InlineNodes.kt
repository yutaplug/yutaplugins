package com.github.yutaplug.fixes.markdown

import SpoilerSpan
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import com.discord.stores.StoreStream
import com.discord.utilities.color.ColorCompat
import com.discord.utilities.spans.ClickableSpan
import com.discord.utilities.string.StringUtilsKt
import com.discord.utilities.textprocessing.MessageParseState
import com.discord.utilities.textprocessing.MessageRenderContext
import com.discord.utilities.textprocessing.node.UrlNode
import com.github.yutaplug.fixes.ThemeUi
import java.text.DateFormat
import java.util.Date
import java.util.regex.Matcher
import java.util.regex.Pattern

/** [color] at about a tenth of its strength, for the background behind it. */
internal fun faint(color: Int): Int = (25 shl 24) or (color and 0xFFFFFF)

/**
 * A masked link (`[text](url)`): its text drawn from the nodes it was parsed into, then made a link except over hidden
 * spoilers (which would show its color) and mentions or other links in it (which keep their own tap).
 */
internal object MaskedLinks {
    fun render(
        link: UrlNode<MessageRenderContext>,
        text: String,
        content: Collection<ChatNode>,
        builder: SpannableStringBuilder,
        context: MessageRenderContext,
    ) {
        val start = builder.length
        for (node in content) node.render(builder, context)
        val end = builder.length
        // Nothing drawn: nothing to link.
        if (start == end) return
        val url = try {
            StringUtilsKt.toPunyCodeASCIIUrl(link.url)
        } catch (_: Throwable) {
            link.url
        }
        val linkColor = linkColorOf(context)
        val skip = ArrayList<IntArray>()
        for (spoiler in builder.getSpans(start, end, SpoilerSpan::class.java)) {
            // Its `l` is whether it's revealed.
            if (!spoiler.l) skip.add(intArrayOf(builder.getSpanStart(spoiler), builder.getSpanEnd(spoiler)))
        }
        for (other in builder.getSpans(start, end, ClickableSpan::class.java)) {
            skip.add(intArrayOf(builder.getSpanStart(other), builder.getSpanEnd(other)))
        }
        skip.sortBy { it[0] }
        var from = start
        for (range in skip) {
            linkSpan(builder, from, Math.max(start, range[0]), linkColor, url, text, context)
            from = Math.max(from, Math.min(end, range[1]))
        }
        linkSpan(builder, from, end, linkColor, url, text, context)
    }

    private fun linkSpan(
        builder: SpannableStringBuilder,
        from: Int,
        to: Int,
        color: Int,
        url: String,
        text: String,
        context: MessageRenderContext,
    ) {
        if (to <= from) return
        val span = ClickableSpan(
            color,
            false,
            {
                context.onLongPressUrl?.invoke(url)
                kotlin.Unit.a
            },
            { view ->
                context.onClickUrl?.invoke(view.context, url, text)
                kotlin.Unit.a
            },
        )
        builder.setSpan(span, from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** `</name:id>` (also `</name sub:id>`): the command in the link color. Tapping it puts it in the message box. */
internal class CommandMentionRule : ChatRule(COMMAND_MENTION) {
    override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec =
        ChatSpec(CommandMentionNode(match.group(1)!!.trim()), state)
}

private class CommandMentionNode(private val name: String) : ChatNode() {
    override fun render(builder: SpannableStringBuilder, context: MessageRenderContext) {
        val tint = linkColorOf(context)
        val typed = "/$name"
        val from = builder.length
        builder.append(typed)
        val looks = arrayOf<Any>(
            // Like newer Discord: the slash command picker then offers it.
            ClickableSpan(tint, false, null, {
                StoreStream.getChat().replaceChatText("$typed ")
                kotlin.Unit.a
            }),
            BackgroundColorSpan(faint(tint)),
            StyleSpan(Typeface.BOLD),
        )
        for (look in looks) builder.setSpan(look, from, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** The color links have in this text. */
private fun linkColorOf(context: MessageRenderContext) = ColorCompat.getThemedColor(context.context, context.linkColorAttrResId)

/**
 * `<t:unix:s>` and `<t:unix:S>`: the short date with the short or medium time, styles newer than 126.21's own
 * timestamp rule. Drawn like Discord's timestamps, and tapping one shows the full date.
 */
internal class ShortTimestampRule : ChatRule(SHORT_TIMESTAMP) {
    override fun parse(match: Matcher, parser: ChatParser, state: MessageParseState): ChatSpec {
        val moment = Date(1000L * match.group(1)!!.toLong())
        val time = if (match.group(2) == "S") DateFormat.MEDIUM else DateFormat.SHORT
        val shown = DateFormat.getDateTimeInstance(DateFormat.SHORT, time).format(moment)
        val full = DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.SHORT).format(moment)
        return ChatSpec(TimestampNode(shown, full), state)
    }
}

private class TimestampNode(private val shown: String, private val full: String) : ChatNode() {
    override fun render(builder: SpannableStringBuilder, context: MessageRenderContext) {
        val at = builder.length
        builder.append(shown)
        val shade = ThemeUi.color(context.context, "colorBackgroundModifierAccent", Color.TRANSPARENT)
        val looks = arrayOf<Any>(
            ClickableSpan(null, false, null, {
                context.onTimestampClicked(full)
                kotlin.Unit.a
            }),
            BackgroundColorSpan(shade),
        )
        for (look in looks) builder.setSpan(look, at, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** These rules' patterns, compiled once rather than for each parse. */
private val COMMAND_MENTION: Pattern = Pattern.compile("^</([^\\s:<>][^:<>\\n]{0,99}):([0-9]{1,20})>")
private val SHORT_TIMESTAMP: Pattern = Pattern.compile("^<t:(-?\\d{1,17}):([sS])>")
