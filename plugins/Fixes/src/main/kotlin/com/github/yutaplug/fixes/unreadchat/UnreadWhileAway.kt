package com.github.yutaplug.fixes.unreadchat

import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.Hook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.models.application.Unread
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemTextChannel
import com.discord.widgets.channels.list.items.ChannelListItemThread
import rx.Observable
import rx.Subscription
import rx.functions.Func2

/**
 * Discord marks the open channel read whenever its chat is scrolled to the bottom, also while the channel list covers
 * it. Here that waits until the chat is back in front ([ChatCover]).
 *
 * Until then the channel shows as unread. Discord never counts mentions in the open channel (a DM's only sign of being
 * unread) nor puts the unread mark next to it, so while the chat is covered both do. The "New messages" line is worked
 * out only when a channel opens, so that's done again when coming back to unread messages.
 */
internal class UnreadWhileAway(api: PatcherAPI) : UnreadPart("UnreadWhileAway", api) {
    @Volatile private var covered = false

    /** Off once the fix stops: what it added to Discord's streams stays there until another channel opens. */
    @Volatile private var active = false

    /** Whether the open channel was opened since the fix started, so its marking as read goes through here. */
    @Volatile private var followed = false

    private var watch: Subscription? = null

    private val channelMarkId by lazy { Utils.getResId("channels_item_channel_unread", "id") }
    private val threadMarkId by lazy { Utils.getResId("channels_item_thread_unread", "id") }

    override fun start() {
        active = true
        followed = false
        // Which channel to mark read, or 0 for none. Runs once per opened channel, like the one below.
        patchStream("com.discord.stores.StoreMessageAck\$init\$1", "call") { original, _ ->
            followed = true
            @Suppress("UNCHECKED_CAST")
            Observable.j(
                original as Observable<Long>,
                ChatCover.observe(),
                Func2<Long, Boolean, Long> { channelId, away -> if (away && active) 0L else channelId },
            )
        }
        // The message the "New messages" line goes after. Following the stream anew makes it look at what's read now.
        patchStream("com.discord.stores.StoreReadStates\$computeUnreadMarker\$3", "invoke") { original, channelId ->
            @Suppress("UNCHECKED_CAST")
            val marker = original as Observable<Unread.Marker>
            var first = true
            ChatCover.observe()
                .y { away ->
                    val follow = first || (active && !away && hasUnread(channelId as Long))
                    first = false
                    follow
                }
                .Y { marker }
        }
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
                if (away && !followed) OpenChannel.setUpAgain(logger)
            }
        }
    }

    override fun stop() {
        active = false
        watch?.unsubscribe()
        watch = null
        if (covered) countMentions(false)
        covered = false
    }

    /** Hooks a lambda of Discord's that returns a stream, at the untyped method its caller uses. */
    private fun patchStream(type: String, name: String, change: (Observable<*>, Any?) -> Observable<*>) {
        patcher.patch(
            Class.forName(type).declaredMethods.first { it.name == name && it.returnType == Any::class.java },
            Hook { call ->
                val original = call.result as? Observable<*> ?: return@Hook
                call.result = change(original, call.args[0])
            },
        )
    }

    private fun hasUnread(channelId: Long): Boolean {
        val read = StoreStream.getMessageAck().getForChannel(channelId)?.messageId ?: return false
        return (StoreStream.getMessagesMostRecent().mostRecentIds[channelId] ?: return false) > read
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
