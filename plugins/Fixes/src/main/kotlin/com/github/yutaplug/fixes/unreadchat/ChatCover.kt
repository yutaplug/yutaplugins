package com.github.yutaplug.fixes.unreadchat

import com.discord.panels.PanelState
import com.discord.stores.StoreStream
import com.discord.widgets.tabs.NavigationTab
import rx.Observable
import rx.functions.Func3

/** Whether something is open over the chat: the channel list, the member list, or another tab at the bottom. */
internal object ChatCover {
    fun observe(): Observable<Boolean> {
        val navigation = StoreStream.getNavigation()
        // Only StoreStream's Companion has it, and from Kotlin that name means the nested class: read the field.
        val tabs = (StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion).tabsNavigation
        return Observable.i(
            navigation.observeLeftPanelState(),
            navigation.observeRightPanelState(),
            tabs.observeSelectedTab(),
            Func3<PanelState, PanelState, NavigationTab, Boolean> { left, right, tab ->
                left === PanelState.c.a || right === PanelState.c.a || tab != NavigationTab.HOME
            },
        ).r()
    }
}
