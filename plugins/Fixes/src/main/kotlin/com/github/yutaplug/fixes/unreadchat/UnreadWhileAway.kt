package com.github.yutaplug.fixes.unreadchat

import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.Hook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemTextChannel
import com.discord.widgets.channels.list.items.ChannelListItemThread
import rx.Subscription

/**
 * Discord marks the open channel read whenever its chat is scrolled to the bottom, also while the channel list covers
 * it. Here that waits until the chat is back in front ([ChatCover], [HeldReads]).
 *
 * Until then the channel shows as unread. Discord never counts mentions in the open channel (a DM's only sign of being
 * unread) nor puts the unread mark next to it, so while the chat is covered both do. The "New messages" line is worked
 * out only when a channel opens, so that's done again when coming back to unread messages.
 */
internal class UnreadWhileAway(api: PatcherAPI) : UnreadPart("UnreadWhileAway", api) {
    @Volatile private var covered = false

    private val reads = HeldReads(patcher) { ChatCover.observe() }
    private var watch: Subscription? = null

    private val channelMarkId by lazy { Utils.getResId("channels_item_channel_unread", "id") }
    private val threadMarkId by lazy { Utils.getResId("channels_item_thread_unread", "id") }

    override fun start() {
        reads.start()
        // Discord tells the count which channel is open again each time anything about that channel changes.
        patcher.patch(
            StoreStream::class.java.getDeclaredMethod("handleChannelSelected", Long::class.javaPrimitiveType),
            Hook { if (covered) StoreStream.getMentions().handleChannelSelected(0L) },
        )
        patchRow(WidgetChannelsListAdapter.ItemChannelText::class.java)
        patchRow(WidgetChannelsListAdapter.ItemChannelThread::class.java)
        watch = ChatCover.observe().subscribe {
            val away = this == true
            if (away != covered) {
                covered = away
                countMentions(away)
                if (away && !reads.followed) OpenChannel.setUpAgain(logger)
            }
        }
    }

    override fun stop() {
        reads.stop()
        watch?.unsubscribe()
        watch = null
        if (covered) countMentions(false)
        covered = false
    }

    /** Has Discord count the open channel's mentions too, by telling the count that no channel is open. */
    private fun countMentions(count: Boolean) {
        ChannelSelector.getInstance().dispatcher.schedule {
            StoreStream.getMentions().handleChannelSelected(if (count) 0L else StoreStream.getChannelsSelected().id)
        }
    }

    private fun patchRow(row: Class<*>) {
        patcher.patch(
            row.getDeclaredMethod("onConfigure", Int::class.javaPrimitiveType, ChannelListItem::class.java),
            Hook { call ->
                if (!covered) return@Hook
                val item = call.args[1]
                val markId = if (item is ChannelListItemTextChannel) {
                    if (!item.selected || !item.isUnread || item.muted) return@Hook
                    channelMarkId
                } else if (item is ChannelListItemThread) {
                    if (!item.selected || !item.isUnread || item.muted) return@Hook
                    threadMarkId
                } else {
                    return@Hook
                }
                (call.thisObject as RecyclerView.ViewHolder).itemView.findViewById<View>(markId)?.visibility = View.VISIBLE
            },
        )
    }
}
