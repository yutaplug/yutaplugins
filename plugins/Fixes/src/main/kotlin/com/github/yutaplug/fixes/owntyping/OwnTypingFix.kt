package com.github.yutaplug.fixes.owntyping

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.aliucord.patcher.Hook
import com.discord.api.user.TypingUser
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserTyping
import com.github.yutaplug.fixes.Fix

/**
 * Shows you in the line above the chat box while you type, as others see it. Discord's server tells you about your own
 * typing too, and the app ignores it (`StoreUserTyping.handleTypingStart`). This goes by that event, not by the chat box:
 * so nothing shows while Silent typing is on, and typing on another device does show.
 *
 * You're put in Discord's own list of who's typing, so everything that reads it works as for anyone else, like the
 * CustomTypingIndicator plugin, which shows the emojis and phrase that came with the event.
 */
internal class OwnTypingFix :
    Fix(
        "OwnTyping",
        "Show your own typing",
        "\"… is typing\" above the chat box shows you too, like others see it: not while Silent typing is on, and also " +
            "when you type on another device. Works with the CustomTypingIndicator plugin.",
    ) {
    /** Your last typing in each channel and when it ends. Only used on Discord's store thread. */
    private val current = HashMap<Long, Pair<TypingUser, Long>>()

    private val timer = Handler(Looper.getMainLooper())

    private val typingUsers by lazy {
        StoreUserTyping::class.java.getDeclaredField("typingUsers").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        patcher.patch(
            StoreUserTyping::class.java.getDeclaredMethod("handleTypingStart", TypingUser::class.java),
            Hook { call ->
                val typing = call.args[0] as TypingUser
                if (typing.d() == StoreStream.getUsers().me.id) show(call.thisObject as StoreUserTyping, typing)
            },
        )
    }

    private fun show(store: StoreUserTyping, typing: TypingUser) {
        val channel = typing.a()
        @Suppress("UNCHECKED_CAST")
        val all = typingUsers.get(store) as HashMap<Long, MutableSet<Long>>
        if (all.getOrPut(channel) { HashSet() }.add(typing.d())) store.markChanged()
        current[channel] = Pair(typing, SystemClock.elapsedRealtime() + LASTS_MS)
        timer.postDelayed({ onStoreThread { endIfOver(store, channel) } }, LASTS_MS)
    }

    /** Sending a message ends it before that, which Discord does by itself. */
    private fun endIfOver(store: StoreUserTyping, channel: Long) {
        val (typing, end) = current[channel] ?: return
        // Typed on: a later timer ends it.
        if (SystemClock.elapsedRealtime() < end) return
        current.remove(channel)
        StoreUserTyping.`access$handleTypingStop`(store, typing)
    }

    override fun stop(context: Context) {
        timer.removeCallbacksAndMessages(null)
        onStoreThread {
            val store = StoreStream.getUsersTyping()
            for ((typing, _) in current.values) StoreUserTyping.`access$handleTypingStop`(store, typing)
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
