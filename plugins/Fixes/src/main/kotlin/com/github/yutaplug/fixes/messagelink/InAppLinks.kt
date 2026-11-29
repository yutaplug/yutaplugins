package com.github.yutaplug.fixes.messagelink

import android.content.Context
import android.os.SystemClock
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.await
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreMessagesLoader
import com.discord.stores.StoreNavigation
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.discord.utilities.rest.RestAPI
import com.discord.utilities.uri.UriHandler
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.github.yutaplug.fixes.Fix
import rx.functions.Action0
import java.util.Collections
import java.util.regex.Pattern

/**
 * Discord links, and jumping to messages:
 * - `discord.com/channels/...` links open in the app; 126.21 sends them to the browser.
 * - Jumping to a message in a thread or forum post the app hasn't loaded (from a link, search or a reminder) did
 *   nothing: Discord waits a moment for the channel to appear but never loads it. It's loaded first now.
 * - After jumping to another channel, the chat could scroll away from the message: opening a channel also scrolls to
 *   the last unread message, and a scroll Discord already replaced can still run once more (its retries go on) and
 *   cut the newer one short.
 */
internal class InAppLinks :
    Fix(
        "MessageLinkFix",
        "Message links",
        "Opens message, channel and forum post links in Aliucord instead of the browser, and stops jumping to " +
            "a message from sometimes scrolling to the end of the chat instead.",
    ) {
    /** The channel the last jump went to, and until when (uptime) opening it doesn't scroll to unread messages. */
    @Volatile private var jumpedTo = 0L

    @Volatile private var jumpedUntil = 0L

    /** Channels being loaded for a jump, and those whose jump goes through again once loaded. */
    private val loading: MutableSet<Long> = Collections.synchronizedSet(HashSet())
    private val jumpingAgain: MutableSet<Long> = Collections.synchronizedSet(HashSet())

    private val navigation by lazy { (StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion).tabsNavigation }

    /** What the chat passes when it scrolls to unread messages after opening a channel. */
    private val openingScroll by lazy {
        Class.forName("com.discord.widgets.chat.list.adapter.WidgetChatListAdapter\$HandlerOfUpdates\$run\$1").getField("INSTANCE").get(null)
    }

    override fun start(context: Context) {
        patcher.patch(
            UriHandler::class.java.getDeclaredMethod(
                "handle",
                Context::class.java,
                String::class.java,
                java.lang.Boolean.TYPE,
                java.lang.Boolean.TYPE,
                Function0::class.java,
            ),
            PreHook { call ->
                val target = (call.args[1] as? String)?.let { read(it) } ?: return@PreHook
                if (openInApp(call.args[0] as Context, target)) call.result = null
            },
        )
        patcher.patch(
            StoreMessagesLoader::class.java.getDeclaredMethod("jumpToMessage", java.lang.Long.TYPE, java.lang.Long.TYPE),
            PreHook { call ->
                val channel = call.args[0] as Long
                if (channel <= 0L || (call.args[1] as Long) <= 1L) return@PreHook
                val known = StoreStream.getChannels().getChannel(channel) != null
                if (!known && !jumpingAgain.contains(channel)) {
                    call.result = null
                    if (loading.add(channel)) {
                        val message = call.args[1] as Long
                        Utils.threadPool.execute { loadAndJump(channel, message) }
                    }
                } else {
                    jumpedTo = channel
                    jumpedUntil = SystemClock.uptimeMillis() + KEEP_JUMP_MS
                }
            },
        )
        patcher.patch(
            WidgetChatListAdapter::class.java.getDeclaredMethod("scrollToMessageId", java.lang.Long.TYPE, Action0::class.java),
            PreHook { call ->
                val done = call.args[1] as? Action0 ?: return@PreHook
                if (done !== openingScroll || call.args[0] != StoreMessagesLoader.SCROLL_TO_LAST_UNREAD) return@PreHook
                val chat = call.thisObject as WidgetChatListAdapter
                if (chat.data.channelId == jumpedTo && SystemClock.uptimeMillis() <= jumpedUntil) {
                    // Opening the channel of a jump: the jump does the scrolling. Its callback has nothing to do.
                    done.call()
                    call.result = null
                }
            },
        )
        patcher.patch(
            WidgetChatListAdapter.ScrollToWithHighlight::class.java.getDeclaredMethod("run"),
            PreHook { call ->
                val scroll = call.thisObject as WidgetChatListAdapter.ScrollToWithHighlight
                // Replaced by a newer scroll: it would scroll away and then end the newer one.
                if (WidgetChatListAdapter.`access$getScrollToWithHighlight$p`(scroll.adapter) !== scroll) call.result = null
            },
        )
    }

    override fun stop(context: Context) {
        jumpedTo = 0L
        jumpedUntil = 0L
        loading.clear()
        jumpingAgain.clear()
    }

    /** Where a Discord link points: server, channel (0 for none) and message (0 for none). Null for any other link. */
    private fun read(url: String): LongArray? {
        val m = CHANNELS_LINK.matcher(url.trim())
        if (!m.matches()) return null
        val server = if (m.group(1) == "@me") 0L else number(m.group(1)) ?: return null
        val channel = m.group(2)?.let { number(it) ?: return null } ?: 0L
        val message = m.group(3)?.let { number(it) ?: return null } ?: 0L
        // A DM link without a channel goes nowhere.
        if (server == 0L && channel == 0L) return null
        return longArrayOf(server, channel, message)
    }

    /** An id: 0 and 1 are Discord's placeholders, not real ids. */
    private fun number(text: String): Long? = text.toLongOrNull()?.takeIf { it > 1L }

    /** False leaves the link to Discord (a server you're not in). */
    private fun openInApp(context: Context, target: LongArray): Boolean {
        val server = target[0]
        val channel = target[1]
        val message = target[2]
        if (message != 0L) {
            StoreStream.getMessagesLoader().jumpToMessage(channel, message)
            return true
        }
        if (channel != 0L) {
            val selector = ChannelSelector.getInstance()
            // Discord's way to open a channel it doesn't have loads it only with a forum experiment on.
            if (StoreStream.getChannels().getChannel(channel) == null) {
                selector.findAndSetThread(context, channel)
            } else {
                selector.findAndSet(context, channel)
            }
        } else {
            if (StoreStream.getGuilds().getGuild(server) == null) return false
            StoreStream.getGuildSelected().set(server)
        }
        navigation.selectHomeTab(StoreNavigation.PanelAction.CLOSE, true)
        return true
    }

    /** Background thread: loads [channel] (a thread or forum post), then jumps. Without it, the jump fails as before. */
    private fun loadAndJump(channel: Long, message: Long) {
        try {
            val (loaded, error) = RestAPI.getApi().getChannel(channel).await()
            if (loaded != null && ChannelUtils.H(loaded)) {
                // Added the way Discord adds a thread it opens.
                val selector = ChannelSelector.getInstance()
                selector.dispatcher.schedule { selector.stream.handleThreadCreateOrUpdate(loaded) }
            } else if (error != null) {
                logger.warn("Could not load channel $channel: $error")
            }
        } finally {
            loading.remove(channel)
            // Marked only during this call, so only this jump skips the loading above.
            jumpingAgain.add(channel)
            try {
                StoreStream.getMessagesLoader().jumpToMessage(channel, message)
            } finally {
                jumpingAgain.remove(channel)
            }
        }
    }

    private companion object {
        const val KEEP_JUMP_MS = 15_000L

        /** `discord.com/channels/<server or @me>[/<channel>[/<message>]]`, also discordapp.com, ptb, canary and www. */
        val CHANNELS_LINK: Pattern = Pattern.compile(
            "https?://(?:(?:www|ptb|canary)\\.)?discord(?:app)?\\.com(?::(?:80|443))?/channels/(@me|\\d{1,19})" +
                "(?:/(\\d{1,19}))?(?:/(\\d{1,19}))?/?(?:[?#].*)?",
            Pattern.CASE_INSENSITIVE,
        )
    }
}
