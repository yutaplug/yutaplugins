package com.github.yutaplug.fixes.datasaver

import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.app.AppActivity
import com.discord.panels.PanelState
import com.discord.stores.StoreMessagesLoader
import com.discord.stores.StoreStream
import com.discord.stores.`StoreMessagesLoader$tryLoadMessages$3`
import com.discord.utilities.channel.ChannelSelector
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.OpenActivities
import rx.Subscription

/**
 * Tapping a server opens the channel you were in last there, and loads its messages, behind the channel list. Here
 * that waits until the list closes, which picking a channel does too.
 *
 * Only a channel's first messages wait, never a jump to one or more of them while scrolling. The hook is on the function
 * that sends the request, which runs once per request. Its caller holds the message loader's lock, so nothing here waits
 * for another one: only values the stores have already published are read.
 */
internal class HeldChats(private val logger: Logger, private val isWanted: () -> Boolean) {
    @Volatile private var listOpen = false

    /** Whether the open channel's messages are waiting. */
    @Volatile private var waiting = false

    private var following: Subscription? = null

    private val tryLoading by lazy {
        StoreMessagesLoader::class.java.declaredMethods.first { it.name == "tryLoadMessages\$default" }.apply { isAccessible = true }
    }

    fun start(patcher: FixPatcher) {
        tryLoading
        following = StoreStream.getNavigation().observeLeftPanelState().subscribe {
            listOpen = this is PanelState.c || this is PanelState.d
            // Picking a channel closes the list too: by then that one is open, and the one that waited isn't loaded.
            if (!listOpen && waiting) Utils.mainThread.postDelayed({ if (!listOpen) release() }, SETTLE_MS)
        }
        patcher.patch(
            `StoreMessagesLoader$tryLoadMessages$3`::class.java.getDeclaredMethod(
                "invoke",
                java.lang.Long.TYPE,
                java.lang.Long::class.java,
                java.lang.Long::class.java,
                java.lang.Long::class.java,
            ),
            PreHook { call ->
                // 0 is Discord's "from where you left off", for a channel that isn't loaded yet.
                if (!listOpen || call.args[1] != 0L || call.args[2] != null || call.args[3] != null) return@PreHook
                if (!canWait(call.args[0] as Long) || !isWanted()) return@PreHook
                waiting = true
                // The list may have closed since, before it was known that something waits.
                if (listOpen) {
                    call.result = null
                } else {
                    waiting = false
                }
            },
        )
    }

    /** Only a server's channel, open in the chat behind the list. The call screen's chat has no list to close. */
    private fun canWait(channelId: Long): Boolean {
        val open = StoreStream.getChannelsSelected().selectedChannel ?: return false
        return open.k() == channelId && open.i() != 0L && OpenActivities.front() is AppActivity.Main
    }

    /** Loads the open channel's messages if they're waiting. */
    fun release() {
        if (!waiting) return
        waiting = false
        ChannelSelector.getInstance().dispatcher.schedule {
            try {
                // As Discord calls it when the app comes to the front: only what isn't loaded yet.
                tryLoading.invoke(null, StoreStream.getMessagesLoader(), 0L, false, true, false, null, null, 59, null)
            } catch (e: Throwable) {
                logger.error("Couldn't load the chat that was waiting", e)
            }
        }
    }

    fun stop() {
        following?.unsubscribe()
        following = null
        listOpen = false
        release()
    }

    private companion object {
        const val SETTLE_MS = 250L
    }
}
