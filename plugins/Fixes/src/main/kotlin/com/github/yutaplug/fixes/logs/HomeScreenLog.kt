package com.github.yutaplug.fixes.logs

import com.aliucord.Logger
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.panels.OverlappingPanelsLayout
import com.discord.panels.PanelState
import com.discord.stores.StoreChannelsSelected
import com.discord.stores.StoreStream
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import rx.Observable
import rx.Subscription

/**
 * Diagnostics for the DM list flashing before a channel opens (website suggestion 210): Discord logs nothing about
 * what its home screen shows. Each change of the selected server and channel, the side panel, the tab, and whose
 * channels the list shows gets one line, so a log says which of them went to the DMs and when.
 *
 * Everything here only runs when one of those changes, except the list, whose hook compares one id.
 */
internal object HomeScreenLog {
    private val log = Logger("Fixes/Home")
    private val subscriptions = ArrayList<Subscription>()

    /** The server the channel list last showed, 0 for the DMs. */
    private var listed = -1L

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
