package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.views.channelsidebar.GuildChannelSideBarActionsView
import com.discord.views.channelsidebar.PrivateChannelSideBarActionsView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import java.util.Collections
import java.util.WeakHashMap

/**
 * Hides the buttons above the member list that are picked on its page. Discord never shows or hides them itself, so
 * they're hidden each time it sets the row up, and shown again when the fix stops. The row is set up again whenever the
 * chat's screen comes back, so a change shows once the settings are closed.
 */
internal class HideMemberButtonsFix :
    Fix(
        "HideMemberListButtons",
        "Hide member list buttons",
        "Pick which buttons to hide above the member list, which you open by swiping left: Search, Threads, Pins, " +
            "Notifications, Settings, and Call and Video in DMs. Media is there only while Media, files and links is on.",
    ) {
    override val onlyOptions get() = true

    private val search = FixOption(
        "memberButtonsHideSearch",
        "Search",
        "In DMs and forums, and in other channels when Search is there instead of Threads.",
        false,
    )
    private val threads = FixOption("memberButtonsHideThreads", "Threads", "Opens the channel's threads.", false)
    private val pins = FixOption("memberButtonsHidePins", "Pins", "Opens the channel's pinned messages.", false)
    private val notifications = FixOption(
        "memberButtonsHideNotifications",
        "Notifications",
        "Opens the channel's or DM's notification settings.",
        false,
    )
    private val channelSettings =
        FixOption("memberButtonsHideSettings", "Settings", "Opens the channel's settings.", false)

    /** The DM member list option of Hide call buttons, which does the hiding. */
    private val calls = FixOption(
        "hideCallsDmMembers",
        "Call and Video",
        "The call buttons in DMs. The same option as DM member list in Hide call buttons.",
        false,
        "HideCallButtons",
    )

    override val fixOptions get() = listOf(search, threads, pins, notifications, channelSettings, calls)

    /** The buttons hidden now. Weak, they belong to their screens. */
    private val hidden: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    override fun start(context: Context) {
        val hideSearch = isOptionOn(search)
        val hideThreads = isOptionOn(threads)
        val hideNotifications = isOptionOn(notifications)

        val inServers = ArrayList<Int>()
        if (isOptionOn(pins)) inServers.add(id("channel_sidebar_actions_pins"))
        if (hideNotifications) inServers.add(id("channel_sidebar_actions_notifications"))
        if (isOptionOn(channelSettings)) inServers.add(id("channel_sidebar_actions_settings"))
        if (inServers.isNotEmpty() || hideSearch || hideThreads) {
            val firstId = id("channel_sidebar_actions_search_or_threads")
            patcher.patch(
                GuildChannelSideBarActionsView::class.java.declaredMethods.single { it.name == "a" && it.parameterTypes.size == 9 },
                Hook { call ->
                    val row = call.thisObject as View
                    for (button in inServers) show(row, button, false)
                    // One button is either of the two, and can change with the channel.
                    show(row, firstId, if (call.args[SHOWS_SEARCH] == true) !hideSearch else !hideThreads)
                },
            )
        }

        val inDms = ArrayList<Int>()
        if (hideSearch) inDms.add(id("private_channel_sidebar_actions_search"))
        if (hideNotifications) inDms.add(id("private_channel_sidebar_actions_notifications"))
        if (inDms.isNotEmpty()) {
            patcher.patch(
                PrivateChannelSideBarActionsView::class.java.declaredMethods.single { it.name == "a" && it.parameterTypes.size == 5 },
                Hook { call -> for (button in inDms) show(call.thisObject as View, button, false) },
            )
        }
    }

    private fun show(row: View, buttonId: Int, shown: Boolean) {
        val button = row.findViewById<View>(buttonId) ?: return
        if (!shown) {
            button.visibility = View.GONE
            hidden.add(button)
        } else if (hidden.remove(button)) {
            button.visibility = View.VISIBLE
        }
    }

    override fun stop(context: Context) {
        for (button in ArrayList(hidden)) button.visibility = View.VISIBLE
        hidden.clear()
    }

    private fun id(name: String) = Utils.getResId(name, "id")

    private companion object {
        /** The argument of the row's setup in servers that makes its first button Search instead of Threads. */
        const val SHOWS_SEARCH = 8
    }
}
