package com.github.yutaplug.fixes.channelmedia

import android.content.Context
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.wrappers.ChannelWrapper
import com.discord.stores.StoreStream
import com.discord.views.channelsidebar.GuildChannelSideBarActionsView
import com.discord.views.channelsidebar.PrivateChannelSideBarActionsView
import com.discord.widgets.channels.WidgetChannelSidebarActionsViewModel
import com.discord.widgets.media.WidgetMedia
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.mediagroups.MediaViewer
import com.github.yutaplug.fixes.onboarding.PickRow
import de.robv.android.xposed.XC_MethodHook
import java.util.WeakHashMap

/**
 * A Media button above the member list, next to Discord's own Search and Pins, which opens the channel's media, files
 * and links ([ChannelMediaPage]).
 */
internal class ChannelMediaFix :
    Fix(
        "ChannelTabs",
        "Media, files and links",
        "Adds a Media button above the member list, which shows everything sent in the channel or DM: images and " +
            "videos, files, and links, like newer Discord. Swipe between images, or hold one to jump to its message.",
    ) {
    private val look = FixChoice(
        "channelMediaLook",
        "Show them as",
        "You can also change this with the button at the top of the page.",
        listOf("A grid" to GRID, "A list" to LIST),
        GRID,
    )

    private val leftTabs = FixOption(
        "channelMediaLeftTabs",
        "Tabs on the left",
        "Puts Media, Files and Links at the left side of the page, with larger text, like newer Discord. Otherwise they're " +
            "in the middle.",
        false,
    )

    private val stillTabs = FixOption(
        "channelMediaNoSwipe",
        "No swiping between tabs",
        "Media, Files and Links only change when you tap them.",
        false,
    )

    override val fixChoices get() = listOf(look)
    override val fixOptions get() = listOf(leftTabs, stillTabs)
    override val fixActions = listOf(
        FixAction(
            "Hide the button in",
            "Pick servers, channels and DMs that don't get the Media button.",
            shows = { (hiddenPlaces().size + hiddenChannels().size).let { if (it == 0) "None" else "$it picked" } },
            isPage = true,
        ) { Utils.openPageWithProxy(it, HiddenPlacesPage(this)) },
    )

    /** They're all read each time the page opens. */
    override fun onChoiceChanged(choice: FixChoice) {}

    override fun onOptionChanged(option: FixOption) {}

    val hasLeftTabs get() = isOptionOn(leftTabs)

    val canSwipeTabs get() = !isOptionOn(stillTabs)

    /**
     * The ids of the servers and DM channels without the button. The row is set up again each time the chat's screen
     * comes back, so a change shows once the settings are closed.
     */
    fun hiddenPlaces(): Set<Long> = savedIds(HIDDEN_KEY)

    fun saveHiddenPlaces(places: Set<Long>) = settings.setString(HIDDEN_KEY, places.joinToString(","))

    /**
     * The ids of single server channels without the button. Kept apart from [hiddenPlaces], since an old server's first
     * channel has the same id as the server.
     */
    fun hiddenChannels(): Set<Long> = savedIds(HIDDEN_CHANNELS_KEY)

    fun saveHiddenChannels(channels: Set<Long>) = settings.setString(HIDDEN_CHANNELS_KEY, channels.joinToString(","))

    private fun savedIds(key: String): Set<Long> {
        val saved = settings.getString(key, "")
        if (saved.isEmpty()) return emptySet()
        val ids = LinkedHashSet<Long>()
        for (id in saved.split(',')) id.toLongOrNull()?.let { ids.add(it) }
        return ids
    }

    /** Whether [channelId], or the channel a thread or post is in, is one of [hiddenChannels]. */
    private fun isHiddenChannel(channelId: Long): Boolean {
        val hidden = hiddenChannels()
        if (hidden.isEmpty()) return false
        if (channelId in hidden) return true
        val channel = StoreStream.getChannels().getChannel(channelId) ?: return false
        return ChannelWrapper(channel).parentId in hidden
    }

    var isGrid: Boolean
        get() = choiceOf(look) == GRID
        set(grid) = settings.setString(look.key, if (grid) GRID else LIST)

    /** The added buttons, by the row they're in. A button knows its row, so it's looked up by its tag. */
    private val rows = WeakHashMap<LinearLayout, Boolean>()

    /** Places a row's buttons once it has a width, and again when that changes. One for all rows: it holds none. */
    private val onRowLayout = View.OnLayoutChangeListener { row, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (right - left == oldRight - oldLeft) return@OnLayoutChangeListener
        // Changing the buttons during the layout itself would be lost.
        row.post { if (rows.containsKey(row)) EvenButtons.place(row as LinearLayout) }
    }

    override fun start(context: Context) {
        patchServers()
        patchDms()
        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                // Media groups does this for every media screen while it's on.
                if (MediaViewer.isAttachedHere) return@Hook
                val screen = call.thisObject as WidgetMedia
                try {
                    if (MediaViewer.isInGroup(screen)) MediaViewer.attach(screen, call.args[0] as View, true)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the swiping to the viewer", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        val added = ArrayList(rows.keys)
        rows.clear()
        SmoothAvatars.clear()
        Utils.mainThread.post { for (row in added) remove(row) }
    }

    /** The row is set up with what its buttons do, which is where its channel is. Its own setup has none yet. */
    private fun patchServers() {
        val searchTap = Class.forName("com.discord.widgets.channels.WidgetChannelSidebarActions\$configureUI\$5")
        val viewState = searchTap.getDeclaredField("\$viewState").apply { isAccessible = true }
        patcher.patch(
            GuildChannelSideBarActionsView::class.java.declaredMethods.single { it.name == "a" && it.parameterTypes.size == 9 },
            afterOthers { call ->
                if (!searchTap.isInstance(call.args[0])) return@afterOthers
                try {
                    val state = viewState.get(call.args[0]) as? WidgetChannelSidebarActionsViewModel.ViewState.Guild
                        ?: return@afterOthers
                    val row = call.thisObject as LinearLayout
                    // A forum has no messages of its own, only its posts do.
                    if (state.isGuildForumChannel || state.guildId in hiddenPlaces() || isHiddenChannel(state.channelId)) {
                        remove(row)
                    } else {
                        show(row, state.channelId, "channel_sidebar_actions_pins")
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't add the Media button", e)
                }
            },
        )
    }

    private fun patchDms() {
        val notificationsTap = Class.forName("com.discord.widgets.channels.WidgetChannelSidebarActions\$configureUI\$3")
        val channelOf = notificationsTap.getDeclaredField("\$channelId").apply { isAccessible = true }
        patcher.patch(
            PrivateChannelSideBarActionsView::class.java.declaredMethods.single { it.name == "a" && it.parameterTypes.size == 5 },
            afterOthers { call ->
                if (!notificationsTap.isInstance(call.args[2])) return@afterOthers
                try {
                    val row = call.thisObject as LinearLayout
                    val channelId = channelOf.getLong(call.args[2])
                    if (channelId in hiddenPlaces()) remove(row) else show(row, channelId, "private_channel_sidebar_actions_search")
                } catch (e: Throwable) {
                    logger.error("Couldn't add the Media button", e)
                }
            },
        )
    }

    /** The highest priority's after-hook runs last: once the fixes that hide buttons in the row have. */
    private fun afterOthers(run: (XC_MethodHook.MethodHookParam) -> Unit) = object : XC_MethodHook(PRIORITY_HIGHEST) {
        override fun afterHookedMethod(param: MethodHookParam) = run(param)
    }

    // region the button

    private fun show(row: LinearLayout, channelId: Long, after: String) {
        val button = row.findViewWithTag(TAG) ?: add(row, after) ?: return
        button.setOnClickListener { Utils.openPageWithProxy(it.context, ChannelMediaPage(this, channelId)) }
        // Each time: the texts and which buttons are hidden can have changed.
        EvenButtons.place(row)
    }

    private fun add(row: LinearLayout, after: String): View? {
        val context = row.context
        // One of the row's own buttons, from a new copy of its layout.
        val spare = LinearLayout(context)
        LayoutInflater.from(context).inflate(Utils.getResId("guild_channel_side_bar_actions_view", "layout"), spare)
        val button = spare.findViewById<TextView>(Utils.getResId("channel_sidebar_actions_settings", "id")) ?: return null
        spare.removeView(button)
        button.id = View.generateViewId()
        button.tag = TAG
        button.text = "Media"
        val color = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        val icon = (if (plugin.hasNewIcons()) PickRow.ownIcon(resources, "new_icon_image", color) else null)
            ?: PickRow.discordIcon(context, "ic_gallery_24dp", color)
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(null, icon, null, null)
        val before = row.findViewById<View>(Utils.getResId(after, "id"))
        row.addView(button, row.indexOfChild(before) + 1)
        rows[row] = true
        row.addOnLayoutChangeListener(onRowLayout)
        return button
    }

    private fun remove(row: LinearLayout) {
        val button = row.findViewWithTag<View>(TAG) ?: return
        rows.remove(row)
        row.removeOnLayoutChangeListener(onRowLayout)
        row.removeView(button)
        EvenButtons.reset(row)
    }

    // endregion

    private companion object {
        const val TAG = "fixesChannelMedia"
        const val HIDDEN_KEY = "channelMediaHiddenIn"
        const val HIDDEN_CHANNELS_KEY = "channelMediaHiddenChannels"
        const val GRID = "grid"
        const val LIST = "list"
    }
}
