package com.github.yutaplug.fixes.owntyping

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.aliucord.patcher.Hook
import com.aliucord.wrappers.ChannelWrapper.Companion.guildId
import com.discord.api.user.TypingUser
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserTyping
import com.github.yutaplug.fixes.Fix

/**
 * Shows you in the line above the chat box while you type, as others see it. Discord's server tells you about your own
 * typing too, and the app ignores it (`StoreUserTyping.handleTypingStart`). This goes by that event, not by the chat box:
 * so nothing shows while Silent typing is on, and typing on another device does show.
 *
 * In DMs and group DMs that event doesn't come, so there it goes by the app's own report that you're typing, once Discord
 * accepted it. Silent typing stops that report too.
 *
 * You're put in Discord's own list of who's typing, so everything that reads it works as for anyone else, like the
 * CustomTypingIndicator plugin, which shows the emojis and phrase that came with the event.
 */
internal class OwnTypingFix :
    Fix(
        "OwnTyping",
        "Show your own typing",
        "\"… is typing\" above the chat box shows you too, like others see it: not while Silent typing is on, and in " +
            "servers also when you type on another device. Works with the CustomTypingIndicator plugin.",
    ) {
    /** Your account's id and when your last typing ends, by channel. Only used on Discord's store thread. */
    private val current = HashMap<Long, Pair<Long, Long>>()

    private val timer = Handler(Looper.getMainLooper())

    private val typingUsers by lazy {
        StoreUserTyping::class.java.getDeclaredField("typingUsers").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        patcher.patch(
            StoreUserTyping::class.java.getDeclaredMethod("handleTypingStart", TypingUser::class.java),
            Hook { call ->
                val typing = call.args[0] as TypingUser
                if (typing.d() == StoreStream.getUsers().me.id) show(call.thisObject as StoreUserTyping, typing.a())
            },
        )

        // Discord accepted the app's report that you're typing: at most once in ten seconds.
        val reported = Class.forName("com.discord.stores.StoreUserTyping\$setUserTyping\$1")
        val channelOf = reported.getDeclaredField("\$channelId").apply { isAccessible = true }
        patcher.patch(
            reported.getDeclaredMethod("invoke", Any::class.java),
            Hook { call ->
                val channel = channelOf.getLong(call.thisObject)
                onStoreThread {
                    // Only DMs and group DMs have no server.
                    if (StoreStream.getChannels().getChannel(channel)?.guildId == 0L) show(StoreStream.getUsersTyping(), channel)
                }
            },
        )
    }

    private fun show(store: StoreUserTyping, channel: Long) {
        val me = StoreStream.getUsers().me.id
        if (typingIn(store).getOrPut(channel) { HashSet() }.add(me)) store.markChanged()
        current[channel] = Pair(me, SystemClock.elapsedRealtime() + LASTS_MS)
        timer.postDelayed({ onStoreThread { endIfOver(store, channel) } }, LASTS_MS)
    }

    /** Sending a message ends it before that, which Discord does by itself. */
    private fun endIfOver(store: StoreUserTyping, channel: Long) {
        val (me, end) = current[channel] ?: return
        // Typed on: a later timer ends it.
        if (SystemClock.elapsedRealtime() < end) return
        current.remove(channel)
        hide(store, channel, me)
    }

    private fun hide(store: StoreUserTyping, channel: Long, me: Long) {
        if (typingIn(store)[channel]?.remove(me) == true) store.markChanged()
    }

    /** Discord's own list: who's typing, by channel. */
    @Suppress("UNCHECKED_CAST")
    private fun typingIn(store: StoreUserTyping) = typingUsers.get(store) as HashMap<Long, MutableSet<Long>>

    override fun stop(context: Context) {
        timer.removeCallbacksAndMessages(null)
        onStoreThread {
            val store = StoreStream.getUsersTyping()
            for ((channel, typing) in current) hide(store, channel, typing.first)
            current.clear()
        }
    }

    private fun onStoreThread(run: () -> Unit) {
        StoreStream.getDispatcherYesThisIsIntentional().schedule { run() }
    }

    private companion object {
        /** As long as Discord shows anyone else's. */
        const val LASTS_MS = 10_000L
    }
}
