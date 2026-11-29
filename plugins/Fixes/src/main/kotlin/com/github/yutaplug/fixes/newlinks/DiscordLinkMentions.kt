package com.github.yutaplug.fixes.newlinks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.models.guild.Guild
import com.discord.simpleast.core.node.Node
import com.discord.stores.StoreStream
import com.discord.utilities.drawable.DrawableCompat
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.spans.ClickableSpan
import com.discord.utilities.textprocessing.AstRenderer
import com.discord.utilities.textprocessing.MessageRenderContext
import com.discord.utilities.textprocessing.node.EmojiNode
import com.discord.utilities.textprocessing.node.SpoilerNode
import com.discord.utilities.textprocessing.node.UrlNode
import com.facebook.drawee.span.DraweeSpanStringBuilder
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import java.util.Collections
import java.util.WeakHashMap
import java.util.regex.Pattern

/**
 * Discord links shown as mentions, as newer Discord does, their parts joined by "›":
 * - a channel of the server you're in: `#channel`, a message in it `#channel › 💬`, a forum post `#forum › #post`;
 * - another server's: `[icon] Server › #channel`, a message in it `[icon] Server › 💬`;
 * - a message in a DM: `@name › 💬`;
 * - a file on Discord's servers: `📎 file.png`.
 * Links to channels this app doesn't know stay links. The mention looks like 126.21's channel mentions, and tapping or
 * long-pressing it does what the link did.
 */
internal class DiscordLinkMentions :
    Fix(
        "NewLinks",
        "Discord links",
        "Shows links to Discord channels, messages and files as mentions with their names, like newer Discord.",
        requiresRestart = true,
    ) {
    /** Links in a spoiler that's still hidden: their icons would show through it. */
    private val hidden: MutableSet<UrlNode<*>> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    override fun start(context: Context) {
        // A spoiler draws its content before covering it, so which links it hides is noted before anything is drawn.
        patcher.patch(
            AstRenderer::class.java.getDeclaredMethod("render", Collection::class.java, Any::class.java),
            PreHook { call ->
                if (call.args[1] is MessageRenderContext) noteHidden(call.args[0] as? Collection<*> ?: return@PreHook, false)
            },
        )
        val draw = PreHook { call ->
            val link = call.thisObject as UrlNode<*>
            val context = call.args[1] as? MessageRenderContext ?: return@PreHook
            // A link with its own text ([text](url)) keeps it.
            if (UrlNode.`access$getMask$p`(link) != null) return@PreHook
            val text = call.args[0] as SpannableStringBuilder
            val start = text.length
            try {
                val parts = parts(link.url) ?: return@PreHook
                draw(text, context, link.url, parts, link in hidden)
                call.result = null
            } catch (e: Throwable) {
                logger.error("Could not show ${link.url} as a mention", e)
                // Back to how it was, so Discord draws the plain link.
                for (span in text.getSpans(start, text.length, Any::class.java)) if (text.getSpanStart(span) >= start) text.removeSpan(span)
                text.delete(start, text.length)
            }
        }
        // The typed method and the bridge Java calls through Object.
        for (type in arrayOf(UrlNode.RenderContext::class.java, Any::class.java)) {
            patcher.patch(UrlNode::class.java.getDeclaredMethod("render", SpannableStringBuilder::class.java, type), draw)
        }
    }

    override fun stop(context: Context) = hidden.clear()

    private fun noteHidden(nodes: Collection<*>, insideHidden: Boolean) {
        for (each in nodes) {
            if (each !is Node<*>) continue
            val hides = insideHidden || (each is SpoilerNode<*> && !each.isRevealed)
            if (each is UrlNode<*>) {
                if (hides) hidden.add(each) else hidden.remove(each)
            }
            each.children?.let { noteHidden(it, hides) }
        }
    }

    // region what a link is

    private sealed class Part {
        class Server(val guild: Guild) : Part()

        class Name(val prefix: String, val text: String) : Part()

        object AMessage : Part()

        class File(val name: String) : Part()
    }

    /** What [url] points at, or null to leave it a link. */
    private fun parts(url: String): List<Part>? {
        val file = FILE_LINK.matcher(url)
        if (file.matches()) return listOf(Part.File(file.group(1)!!))
        val link = CHANNEL_LINK.matcher(url)
        if (!link.matches()) return null
        val allChannels = StoreStream.getChannels()
        val channel = allChannels.getChannel(link.group(2)!!.toLongOrNull() ?: return null) ?: return null
        // Categories have no page to link to.
        if (ChannelUtils.k(channel)) return null
        val toMessage = link.group(3) != null
        val guild = StoreStream.getGuilds().getGuild(channel.i())
        if (guild == null) {
            // Not in a server: only DMs are shown, by the other person's name.
            val isDm = ChannelUtils.B(channel)
            return if (isDm) listOf(Part.Name("@", cut(ChannelUtils.d(channel, Utils.appContext, false).toString())), Part.AMessage) else null
        }
        val named = Part.Name("#", cut(ChannelUtils.c(channel)))
        val forum = forumOf(channel)
        // Messages are drawn for the channel that's open, so that's the server you're in.
        val open = allChannels.getChannel(StoreStream.getChannelsSelected().id)
        if (open != null && open.i() == channel.i()) {
            return when {
                !toMessage -> listOf(named)
                forum != null -> listOf(Part.Name("#", cut(ChannelUtils.c(forum))), named)
                else -> listOf(named, Part.AMessage)
            }
        }
        return listOf(Part.Server(guild), if (!toMessage || forum != null) named else Part.AMessage)
    }

    /** The forum [channel] is a post in, if it is one. */
    private fun forumOf(channel: Channel): Channel? {
        if (!ChannelUtils.H(channel)) return null
        val parent = StoreStream.getChannels().getChannel(channel.u()) ?: return null
        return if (parent.D() == FORUM) parent else null
    }

    /** Newer Discord shortens names to 32 characters. */
    private fun cut(name: String) = if (name.length > 32) name.substring(0, 32) + "…" else name

    // endregion

    // region drawing

    private fun draw(text: SpannableStringBuilder, context: MessageRenderContext, url: String, parts: List<Part>, inSpoiler: Boolean) {
        val ctx = context.context
        val color = ThemeUi.color(ctx, "theme_chat_mention_foreground", Color.WHITE)
        val background = ThemeUi.color(ctx, "theme_chat_mention_background", Color.TRANSPARENT)
        val start = text.length
        var first = true
        for (part in parts) {
            if (!first) text.append(" › ")
            first = false
            when (part) {
                is Part.Server -> {
                    if (!inSpoiler) serverIcon(text, context, part.guild)
                    text.append(part.guild.name ?: "")
                }
                is Part.Name -> text.append(part.prefix).append(part.text)
                Part.AMessage -> icon(text, ctx, "ic_chat_message_white_24dp", color, background, inSpoiler)
                is Part.File -> {
                    icon(text, ctx, "ic_attachment_white_24dp", color, background, inSpoiler)
                    text.append(' ').append(part.name)
                }
            }
        }
        val end = text.length
        // 126.21's channel mention look.
        text.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(BackgroundColorSpan(background), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val tap = ClickableSpan(
            color,
            false,
            {
                context.onLongPressUrl?.invoke(url)
                kotlin.Unit.a
            },
            { view ->
                context.onClickUrl?.invoke(view.context, url, null)
                kotlin.Unit.a
            },
        )
        text.setSpan(tap, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** The server's icon, drawn as Discord draws a custom emoji (it loads the image), but not tappable as one. */
    private fun serverIcon(text: SpannableStringBuilder, context: MessageRenderContext, guild: Guild) {
        if (text !is DraweeSpanStringBuilder) return
        val url = IconUtils.getForGuild(guild) ?: return
        val start = text.length
        EmojiNode<MessageRenderContext>("￼", { _, _, _ -> url }, EmojiNode.EmojiIdAndType.Unicode(guild.name ?: "")).render(text, context)
        for (span in text.getSpans(start, text.length, ClickableSpan::class.java)) text.removeSpan(span)
        text.append(' ')
    }

    private fun icon(text: SpannableStringBuilder, context: Context, name: String, tint: Int, background: Int, inSpoiler: Boolean) {
        val id = Utils.getResId(name, "drawable")
        val drawable = if (id == 0 || inSpoiler) null else DrawableCompat.getDrawable(context, id, tint)
        val at = text.length
        text.append('￼')
        text.setSpan(IconSpan(drawable, background), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** A Discord icon the size of the text, on the mention's background (which doesn't reach a replaced character). */
    private class IconSpan(private val icon: Drawable?, background: Int) : ReplacementSpan() {
        private val fill = Paint().apply { color = background }

        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?) = (paint.textSize * 1.1f).toInt()

        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            val width = getSize(paint, text, start, end, null)
            if (fill.color ushr 24 != 0) canvas.drawRect(x, top.toFloat(), x + width, bottom.toFloat(), fill)
            val drawable = icon ?: return
            val size = paint.textSize.toInt()
            val middle = y + (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2f
            val left = (x + (width - size) / 2f).toInt()
            val top2 = (middle - size / 2f).toInt()
            drawable.setBounds(left, top2, left + size, top2 + size)
            drawable.draw(canvas)
        }
    }

    // endregion

    private companion object {
        const val FORUM = 15

        /** Newer Discord's file link rule: its file servers, `attachments` or `ephemeral-attachments`, any query. */
        val FILE_LINK: Pattern = Pattern.compile(
            "https://(?:[A-Za-z0-9-]+\\.)*(?:(?:media|images)(?:-[A-Za-z0-9]+)?\\.discordapp\\.net|cdn(?:-[A-Za-z0-9]+)?\\.discordapp\\.com)" +
                "/(?:ephemeral-)?attachments/\\d+/\\d+/([A-Za-z0-9._-]*[A-Za-z0-9_-])(?:\\?[A-Za-z0-9?&=_-]*)?",
        )

        val CHANNEL_LINK: Pattern = Pattern.compile("https?://(?:(?:www|canary|ptb)\\.)?discord(?:app)?\\.com/channels/(@me|\\d+)/(\\d+)(?:/(\\d+))?/?")
    }
}
