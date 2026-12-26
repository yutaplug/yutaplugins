package com.github.yutaplug.fixes.unreadchat

import com.aliucord.Logger
import com.discord.stores.SelectedChannelAnalyticsLocation
import com.discord.stores.StoreChannelsSelected
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector

internal object OpenChannel {
    private val selected by lazy {
        StoreChannelsSelected::class.java.getDeclaredField("selectedChannel").apply { isAccessible = true }
    }

    /**
     * Has Discord set the open channel up again, for hooks that only see channels opened after them. The channel Discord
     * opens at startup is often set up before Fixes starts, as is the open one when a part is turned on. Discord does it
     * when anything about the channel differs, so this changes the one thing that's only for its analytics: from where
     * the channel was opened.
     */
    fun setUpAgain(logger: Logger) {
        ChannelSelector.getInstance().dispatcher.schedule {
            try {
                val store = StoreStream.getChannelsSelected()
                val open = selected.get(store) as? StoreChannelsSelected.ResolvedSelectedChannel.Channel
                // Setting it up again would undo your Mark Unread: left for the next time then.
                if (open != null && StoreStream.getMessageAck().getForChannel(open.channel.k())?.isLockedAck != true) {
                    val from = if (open.analyticsLocation == null) SelectedChannelAnalyticsLocation.CHANNEL_LIST else null
                    selected.set(store, StoreChannelsSelected.ResolvedSelectedChannel.Channel(open.channel, open.peekParent, from))
                    store.markChanged()
                }
            } catch (e: Throwable) {
                logger.error("Couldn't set the open channel up again", e)
            }
        }
    }
}
