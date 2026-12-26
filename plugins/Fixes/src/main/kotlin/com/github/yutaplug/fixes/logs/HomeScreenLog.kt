package com.github.yutaplug.fixes.logs

import android.view.View
import com.aliucord.Logger
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.panels.OverlappingPanelsLayout
import com.discord.panels.PanelState
import com.discord.stores.StoreChannelsSelected
import com.discord.stores.StoreStream
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.items.ChannelListItemCategory
import com.discord.widgets.channels.list.items.ChannelListItemPrivate
import com.discord.widgets.channels.list.items.ChannelListItemTextChannel
import com.discord.widgets.chat.list.WidgetChatList
import com.discord.widgets.chat.list.entries.MessageEntry
import rx.Observable
import rx.Subscription

/**
 * Diagnostics for the DM list flashing before a channel opens (website suggestion 210): Discord logs nothing about
 * what its home screen shows. Each change of the selected server and channel, the side panel, the tab, and whose
 * channels the list shows gets one line, so a log says which of them went to the DMs and when. "list drew" and "chat
 * drew" are what was really on screen ([DrawnRows]), which can come later than what was selected.
 *
 * Everything here only runs when one of those changes, except the lists: the channel list's hook compares one id, and
 * when a list's rows change, the first few are looked at.
 */
internal object HomeScreenLog {
    private val log = Logger("Fixes/Home")
    private val subscriptions = ArrayList<Subscription>()

    /** The server the channel list last showed, 0 for the DMs. */
    private var listed = -1L

    private val listRows = DrawnRows(::ownerOfList) { log.info("list drew $it") }
    private val chatRows = DrawnRows(::ownerOfChat) { log.info("chat drew $it") }

    fun start(patcher: PatcherAPI) {
        try {
            patcher.patch(
                WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
                PreHook { call ->
                    val shown = (call.args[0] as WidgetChannelListModel).selectedGuild?.id ?: 0L
                    if (shown != listed) {
                        listed = shown
                        log.info("list shows ${server(shown)}")
                    }
                    // Discord makes this before it first sets the list up.
                    listRows.follow(WidgetChannelsList.`access$getAdapter$p`(call.thisObject as WidgetChannelsList))
                },
            )
            patcher.patch(
                WidgetChatList::class.java.getDeclaredMethod("onViewBound", View::class.java),
                Hook { call ->
                    WidgetChatList.`access$getAdapter$p`(call.thisObject as WidgetChatList)?.let { chatRows.follow(it) }
                },
            )
            // Locked open is the DM list over the whole screen, which Discord does when no DM is open.
            patcher.patch(
                OverlappingPanelsLayout::class.java.getDeclaredMethod(
                    "setStartPanelLockState",
                    OverlappingPanelsLayout.LockState::class.java,
                ),
                PreHook { call -> log.info("left panel lock: ${call.args[0]}") },
            )
            // Only StoreStream's Companion has it, and from Kotlin that name means the nested class: read the field.
            val tabs = (StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion).tabsNavigation
            follow(StoreStream.getGuildSelected().observeSelectedGuildId()) { "selected ${server(it)}" }
            follow(StoreStream.getChannelsSelected().observeResolvedSelectedChannel().r()) { "selected ${channel(it)}" }
            follow(StoreStream.getNavigation().observeLeftPanelState()) { "left panel ${panel(it)}" }
            follow(tabs.observeSelectedTab()) { "tab $it" }
        } catch (e: Throwable) {
            log.error("Couldn't follow the home screen", e)
        }
    }

    fun stop() {
        subscriptions.forEach { it.unsubscribe() }
        subscriptions.clear()
        listRows.stop()
        chatRows.stop()
        listed = -1L
    }

    private fun <T> follow(changes: Observable<T>, describe: (T) -> String) {
        var last: String? = null
        subscriptions.add(
            changes.subscribe {
                // The open channel is also sent again when anything about it changes.
                val now = describe(this)
                if (now != last) {
                    last = now
                    log.info(now)
                }
            },
        )
    }

    private fun ownerOfList(rows: List<*>): String? {
        for (row in rows) {
            when (row) {
                is ChannelListItemPrivate -> return "DMs"
                is ChannelListItemTextChannel -> return server(row.channel.i())
                is ChannelListItemCategory -> return server(row.channel.i())
            }
        }
        return null
    }

    private fun ownerOfChat(rows: List<*>): String? {
        for (row in rows) if (row is MessageEntry) return "channel ${row.message.channelId}"
        return null
    }

    private fun server(id: Long) = if (id == 0L) "DMs" else "server $id"

    private fun channel(selected: StoreChannelsSelected.ResolvedSelectedChannel): String {
        val open = selected.maybeChannel ?: return "no channel (${selected.id})"
        return "channel ${open.k()} of ${server(open.i())}"
    }

    private fun panel(state: PanelState) = when (state) {
        is PanelState.a -> "closed"
        is PanelState.b -> "closing"
        is PanelState.c -> "open"
        is PanelState.d -> "opening"
        else -> state.toString()
    }
}
