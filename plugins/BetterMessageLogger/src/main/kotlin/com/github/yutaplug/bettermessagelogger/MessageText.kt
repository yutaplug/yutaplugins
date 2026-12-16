package com.github.yutaplug.bettermessagelogger

import android.util.TypedValue
import android.view.View
import android.widget.TextView
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.utilities.color.ColorCompat
import com.discord.utilities.textprocessing.DiscordParser
import com.discord.utilities.textprocessing.MessagePreprocessor
import com.discord.utilities.textprocessing.MessageRenderContext
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.facebook.drawee.span.DraweeSpanStringBuilder
import java.util.regex.Pattern

/**
 * A logged message's text outside of chat, drawn by Discord's own message parser (and so with what other plugins add
 * to it, like Fixes' headings). Links and mentions aren't clickable: a tap belongs to the card around the text.
 */
internal class MessageText(private val ui: Ui, private val record: MessageRecord) {
    val hasSpoilers = record.content.contains("||")

    private val view = SimpleDraweeSpanTextView(ui.context, null, 0)
    private var current: DraweeSpanStringBuilder? = null

    fun build(): View {
        // Looks like the plugin's other text; this view has no constructor that takes a style.
        val model: TextView = ui.text("", color = ui.textColor)
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, model.textSize)
        view.typeface = model.typeface
        view.setTextColor(model.textColors)
        view.setLineSpacing(model.lineSpacingExtra, model.lineSpacingMultiplier)
        view.maxLines = MAX_LINES
        show(spoilers = false)
        return view
    }

    fun show(spoilers: Boolean) {
        val text = try {
            parse(spoilers)
        } catch (error: Exception) {
            BetterMessageLogger.instance?.logger?.error("Could not draw a logged message's Markdown", error)
            DraweeSpanStringBuilder().apply { append(record.content) }
        }
        current = text
        view.addOnLayoutChangeListener(Shorten(text))
        view.setDraweeSpanStringBuilder(text)
    }

    private fun parse(spoilers: Boolean): DraweeSpanStringBuilder {
        val context = ui.context
        val me = Filters.myId() ?: 0L
        val rendering = MessageRenderContext(
            context,
            me,
            false,
            mentionedNames(),
            StoreStream.getChannels().channelNames,
            record.guildId?.let { StoreStream.getGuilds().roles[it] } ?: emptyMap(),
            Utils.getResId("colorTextLink", "attr"),
            { _, _, _ -> },
            { _ -> },
            ColorCompat.getThemedColor(context, Utils.getResId("theme_chat_spoiler_bg", "attr")),
            ColorCompat.getThemedColor(context, Utils.getResId("theme_chat_spoiler_bg_visible", "attr")),
            null,
        )
        val processing = MessagePreprocessor(me, if (spoilers) EVERY_SPOILER else emptyList(), null, false, null)
        // Discord allows [text](link) from webhooks, which the log can't tell from bots.
        val options = if (record.bot) DiscordParser.ParserOptions.ALLOW_MASKED_LINKS else DiscordParser.ParserOptions.DEFAULT
        return DiscordParser.parseChannelMessage(context, record.content, rendering, processing, options, false)
    }

    /** The names of the people the message mentions, as in its server. */
    private fun mentionedNames(): Map<Long, String> {
        val names = HashMap<Long, String>()
        val mentions = USER_MENTION.matcher(record.content)
        while (mentions.find()) {
            val id = mentions.group(1)?.toLongOrNull() ?: continue
            val nick = record.guildId?.let { StoreStream.getGuilds().getMember(it, id)?.nick }
            names[id] = nick ?: StoreStream.getUsers().users[id]?.username ?: "unknown-user"
        }
        return names
    }

    /** Cuts [text] after the last line that fits, with an ellipsis: Android only adds one to text without spans. */
    private inner class Shorten(private val text: DraweeSpanStringBuilder) : View.OnLayoutChangeListener {
        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
            val layout = view.layout ?: return
            view.removeOnLayoutChangeListener(this)
            if (layout.lineCount <= MAX_LINES) return
            var end = Math.min(layout.getLineEnd(MAX_LINES - 1), text.length)
            // Room for the ellipsis on a full line.
            if (end - layout.getLineStart(MAX_LINES - 1) > 3) end -= 2
            while (end > 0 && text[end - 1] <= ' ') end--
            view.post {
                // Another text was shown meanwhile.
                if (current !== text) return@post
                text.delete(end, text.length)
                text.append("…")
                view.setDraweeSpanStringBuilder(text)
            }
        }
    }

    private companion object {
        const val MAX_LINES = 6
        val USER_MENTION: Pattern = Pattern.compile("<@!?(\\d+)>")

        /** The parser numbers a message's spoilers from 0. */
        val EVERY_SPOILER = Array(200) { it }.toList()
    }
}
