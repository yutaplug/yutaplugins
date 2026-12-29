package com.github.yutaplug.fixes.forumswipe

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.panels.OverlappingPanelsLayout
import com.discord.stores.SelectedChannelAnalyticsLocation
import com.discord.stores.StoreChannelsSelected
import com.discord.stores.StoreNavigation
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.tabletlayout.DockedPanels

/**
 * A post opened from its forum (or a thread from the thread browser) is opened as a "peek" of its parent: it slides
 * in over the forum, the toolbar shows a back arrow, and Discord locks the channel list closed, so swiping right did
 * nothing. The same post opened from the channel list isn't a peek and swipes to the channel list normally; this
 * makes peeks swipe the same way (the back arrow still goes back to the forum).
 *
 * Discord never expected the channel list to open during a peek, so two things it does around peeks are adjusted:
 * - While a tapped post is looked up, nothing is selected for a moment, and for that Discord locks the channel list
 *   open, which opened it before the post showed. That lock is ignored right after a post is opened from its forum.
 * - Leaving a peek (e.g. by switching servers from the channel list) plays a slide-back animation that draws a still
 *   of the old screen over everything; with the channel list open that still covered it, half see-through. That
 *   animation is skipped while the channel list is open.
 */
internal class ForumPostSwipe :
    Fix(
        "ForumPostSwipe",
        "Swiping out of forum posts",
        "Fixes not being able to swipe to the channel list in a forum post opened from its forum.",
    ) {
    /** The open post's server and forum, while it was opened from its forum. */
    @Volatile
    private var peek: Pair<Long, Long>? = null

    /** When a post was last opened from its forum. */
    @Volatile
    private var peekOpenedAt = 0L

    override fun start(context: Context) {
        // Opening a post from its forum (Discord passes the forum as the peek parent).
        patcher.patch(
            ChannelSelector::class.java.getDeclaredMethod(
                "selectChannel",
                java.lang.Long.TYPE,
                java.lang.Long.TYPE,
                java.lang.Long::class.java,
                SelectedChannelAnalyticsLocation::class.java,
            ),
            PreHook { call -> if (call.args[2] != null) peekOpenedAt = SystemClock.uptimeMillis() },
        )

        // What the channel list is locked to, worked out whenever the selected channel changes.
        patcher.patch(
            Class.forName("com.discord.widgets.home.LeftPanelManager\$observeLockState\$1"),
            "call",
            arrayOf(StoreChannelsSelected.ResolvedSelectedChannel::class.java, java.lang.Long::class.java),
            Hook { call ->
                val selected = call.args[0] as? StoreChannelsSelected.ResolvedSelectedChannel.Channel
                val parent = selected?.peekParent
                val now = if (selected != null && parent != null) Pair(selected.channel.i(), parent) else null
                when {
                    now != null -> call.result = OverlappingPanelsLayout.LockState.UNLOCKED
                    call.result == OverlappingPanelsLayout.LockState.OPEN &&
                        SystemClock.uptimeMillis() - peekOpenedAt < OPENING_MS ->
                        call.result = OverlappingPanelsLayout.LockState.CLOSE
                }
                // If the channel list opened anyway on the way to the post, close it once the post is there.
                if (now != null && now != peek) {
                    Utils.mainThread.post {
                        StoreStream.getNavigation().setNavigationPanelAction(StoreNavigation.PanelAction.CLOSE)
                    }
                }
                peek = now
            },
        )

        // Home's events, as its view model sends them (through Function1's invoke, the one taking any object).
        val events = Class.forName("com.discord.widgets.home.WidgetHome\$onViewBoundOrOnResume\$2")
        val invoke = events.declaredMethods.filter { it.name == "invoke" && it.parameterTypes.size == 1 }
            .let { list -> list.firstOrNull { it.parameterTypes[0] == Any::class.java } ?: list.first() }
        patcher.patch(
            invoke,
            PreHook { call ->
                val event = call.args[0]
                if (event !is WidgetHomeViewModel.Event.AnimatePeekIn && event !is WidgetHomeViewModel.Event.AnimatePeekOut) {
                    return@PreHook
                }
                val home = homeField.get(call.thisObject) as? WidgetHome ?: return@PreHook
                val panels = home.view?.let { findPanels(it) } ?: return@PreHook
                // Skipped (its result is never used).
                if (panels.selectedPanel != OverlappingPanelsLayout.Panel.CENTER || DockedPanels.of(panels) != null) {
                    call.result = null
                }
            },
        )
    }

    private fun findPanels(view: View): OverlappingPanelsLayout? {
        if (view is OverlappingPanelsLayout) return view
        if (view !is ViewGroup) return null
        var i = 0
        while (i < view.childCount) findPanels(view.getChildAt(i++))?.let { return it }
        return null
    }

    private companion object {
        /** How long after a post is opened from its forum a "keep the channel list open" lock is ignored. */
        const val OPENING_MS = 1500L

        val homeField by lazy {
            Class.forName("com.discord.widgets.home.WidgetHome\$onViewBoundOrOnResume\$2")
                .getDeclaredField("this$0").apply { isAccessible = true }
        }
    }

    override fun stop(context: Context) {
        patcher.unpatchAll()
        peek = null
    }
}
