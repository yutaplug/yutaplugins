package com.github.yutaplug.fixes.smallscreensearch

import android.content.Context
import android.content.res.Resources
import android.view.Menu
import android.view.MenuItem
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.wrappers.ChannelWrapper
import com.discord.utilities.device.DeviceUtils
import com.discord.views.channelsidebar.GuildChannelSideBarActionsView
import com.discord.widgets.channels.WidgetChannelSidebarActionsViewModel
import com.discord.widgets.home.WidgetHomeModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption

/**
 * On screens up to 360dp wide (most 720p phones) Discord takes Search out of a server channel's top bar, also when
 * there's room for it, and puts it in the side menu in place of Threads. Here both are where wider screens have them.
 */
internal class SmallScreenSearchFix :
    Fix(
        "SmallScreenSearch",
        "Search button on small screens",
        "Shows the search button above a server's channels on narrow screens too, where Discord moves it to the side " +
            "menu in place of Threads.",
    ) {
    /** The options of Hide top bar items that take Search out of the bar or keep it in the side menu. */
    private val searchElsewhere = listOf("topBarHideSearch", "topBarHideWhole", "topBarSideSearch")
        .map { FixOption(it, "", "", false, "NoBurnIn") }

    override fun start(context: Context) {
        patchTopBar()
        patchSideMenu()
    }

    private fun patchTopBar() {
        val setUp = Class.forName("com.discord.widgets.home.WidgetHomeHeaderManager\$getOnConfigureAction\$1")
        val model = setUp.getDeclaredField("\$this_getOnConfigureAction").apply { isAccessible = true }
        val resources = setUp.getDeclaredField("\$resources").apply { isAccessible = true }
        val searchId = Utils.getResId("menu_chat_search", "id")
        // Hide top bar items hides its buttons later, so it still wins.
        patcher.patch(
            setUp.getDeclaredMethod("call", Any::class.java),
            Hook { call ->
                if (!DeviceUtils.INSTANCE.isSmallScreen(resources.get(call.thisObject) as Resources)) return@Hook
                val channel = (model.get(call.thisObject) as WidgetHomeModel).channel ?: return@Hook
                if (ChannelWrapper(channel).type !in SEARCHABLE) return@Hook
                val item = (call.args[0] as Menu).findItem(searchId) ?: return@Hook
                // Discord's "if there's room" allows only two buttons under 360dp.
                item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                item.isVisible = true
            },
        )
    }

    /** Gives the side menu its Threads button back. Forums and their posts have Search there on every screen. */
    private fun patchSideMenu() {
        val searchTap = Class.forName("com.discord.widgets.channels.WidgetChannelSidebarActions\$configureUI\$5")
        val viewState = searchTap.getDeclaredField("\$viewState").apply { isAccessible = true }
        patcher.patch(
            GuildChannelSideBarActionsView::class.java.declaredMethods.single { it.name == "a" && it.parameterTypes.size == 9 },
            PreHook { call ->
                if (call.args[SHOWS_SEARCH] != true) return@PreHook
                if (!DeviceUtils.INSTANCE.isSmallScreen((call.thisObject as View).resources)) return@PreHook
                val tap = call.args[OPEN_SEARCH]
                if (!searchTap.isInstance(tap)) return@PreHook
                val state = viewState.get(tap) as? WidgetChannelSidebarActionsViewModel.ViewState.Guild ?: return@PreHook
                if (state.isGuildForumChannel || state.isGuildForumPost) return@PreHook
                if (searchElsewhere.any { isOptionOn(it) }) return@PreHook
                call.args[SHOWS_SEARCH] = false
            },
        )
    }

    override fun stop(context: Context) {}

    private companion object {
        /** The channel types with Search in the top bar on wider screens: text, announcements, threads and 15, as Discord has it. */
        val SEARCHABLE = setOf(0, 5, 10, 11, 12, 15)

        /** Arguments of the side menu's setup: what opens the search, and whether its first button is Search. */
        const val OPEN_SEARCH = 0
        const val SHOWS_SEARCH = 8
    }
}
