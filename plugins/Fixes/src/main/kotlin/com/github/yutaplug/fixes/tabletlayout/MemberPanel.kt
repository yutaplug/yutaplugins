package com.github.yutaplug.fixes.tabletlayout

import com.discord.panels.PanelState
import com.discord.stores.StoreStream

/**
 * Whether a docked member list shows, for the three parts of it only. While its panel is closed, Discord doesn't ask
 * for the members, and the channel's name, topic and buttons above them stay another channel's. Everything else still
 * has to be told that it's closed (see [DockedPanels]).
 */
internal object MemberPanel {
    /**
     * Discord's functions that turn the panel's state into what each part follows. They run again for each new state,
     * also for parts from before the window was a tablet's.
     */
    val READERS = arrayOf(
        "com.discord.widgets.channels.memberlist.WidgetChannelMembersListViewModel\$Companion\$observeStoreState\$isPanelOpenObservable\$1",
        "com.discord.widgets.channels.WidgetChannelTopicViewModel\$Companion\$observeNavState\$1",
        "com.discord.widgets.channels.WidgetChannelSidebarActionsViewModel\$Companion\$observeStoreState\$1",
    )

    /** While it's hidden this is false, so the members of a list nobody sees aren't loaded. */
    @Volatile
    var isShown = false
        private set

    fun show(shown: Boolean) {
        if (isShown == shown) return
        isShown = shown
        // Has the readers run again. For everything else nothing changes.
        val navigation = StoreStream.getNavigation()
        navigation.setRightPanelState(StillClosed())
        navigation.setRightPanelState(PanelState.a.a)
    }

    /**
     * Discord skips a state that equals the last one. The closed state doesn't equal this one, so this is passed on,
     * but this equals the closed state, which is how Discord compares it afterwards.
     */
    private class StillClosed : PanelState() {
        override fun equals(other: Any?) = other === this || other === PanelState.a.a

        override fun hashCode() = PanelState.a.a.hashCode()
    }
}
