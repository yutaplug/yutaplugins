package com.github.yutaplug.fixes.tabletlayout

import com.discord.stores.StoreStream
import com.discord.stores.StoreTabsNavigation
import com.discord.widgets.tabs.NavigationTab

/** Which of Discord's tabs is open. Its store is only given out by StoreStream's companion, which Kotlin can't call. */
internal object OpenTab {
    private val store by lazy {
        val companion = StoreStream::class.java.getDeclaredField("Companion").apply { isAccessible = true }.get(null)!!
        companion.javaClass.getDeclaredMethod("getTabsNavigation").invoke(companion) as StoreTabsNavigation
    }

    val now: NavigationTab get() = store.selectedTab

    fun open(tab: NavigationTab) {
        if (now != tab) store.selectTab(tab, false)
    }
}
