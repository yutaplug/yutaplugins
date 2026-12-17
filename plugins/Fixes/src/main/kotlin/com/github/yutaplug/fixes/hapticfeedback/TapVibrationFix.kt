package com.github.yutaplug.fixes.hapticfeedback

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.View
import com.aliucord.patcher.PreHook
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption

/**
 * Newer Discord's slight vibration when tapping some buttons. Each place has a click listener class of its own in
 * Discord, so only those taps are hooked and nothing runs in between. Android plays it, so it follows the phone's own
 * setting for touch vibration and needs no permission.
 */
internal class TapVibrationFix :
    Fix(
        "TapVibration",
        "Vibrate on taps",
        "A slight vibration when you open or close a server folder, tap Search in the bottom bar or tap a server's " +
            "name above its channels, like in newer Discord. Pick where in its options. Touch vibration has to be on in " +
            "your phone's settings.",
    ) {
    private class Place(val option: FixOption, vararg val listeners: String)

    private val places = listOf(
        Place(
            FixOption("tapVibrationFolders", "Server folders", "Opening and closing a folder in the server list.", true),
            "com.discord.widgets.guilds.list.GuildListViewHolder\$FolderViewHolder\$configure\$2",
        ),
        Place(
            FixOption("tapVibrationSearch", "Search in the bottom bar", "Opening search from the bar at the bottom.", true),
            "$BOTTOM_BAR\$6",
        ),
        // Modern channel list's own header passes its taps on to Discord's, so it's covered too.
        Place(
            FixOption("tapVibrationServer", "Server name", "Tapping the server's name above its channels.", true),
            "com.discord.widgets.channels.list.WidgetChannelsList\$configureUI\$3",
        ),
        // Home, Friends, Mentions and User Settings.
        Place(
            FixOption("tapVibrationTabs", "Other tabs in the bottom bar", "Servers, friends, mentions and your settings.", false),
            "$BOTTOM_BAR\$4",
            "$BOTTOM_BAR\$5",
            "$BOTTOM_BAR\$7",
            "$BOTTOM_BAR\$8",
        ),
    )

    override val fixOptions get() = places.map { it.option }

    override fun start(context: Context) {
        for (place in places) {
            if (!isOptionOn(place.option)) continue
            for (listener in place.listeners) {
                patcher.patch(
                    Class.forName(listener).getDeclaredMethod("onClick", View::class.java),
                    // Before the tap does anything, so it's felt right away.
                    PreHook { call -> (call.args[0] as? View)?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) },
                )
            }
        }
    }

    override fun stop(context: Context) {}

    private companion object {
        const val BOTTOM_BAR = "com.discord.widgets.tabs.TabsHostBottomNavigationView\$updateView"
    }
}
