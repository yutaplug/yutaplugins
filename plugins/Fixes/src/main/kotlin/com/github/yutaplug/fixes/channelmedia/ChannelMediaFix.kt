package com.github.yutaplug.fixes.channelmedia

import android.content.Context
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.views.channelsidebar.GuildChannelSideBarActionsView
import com.discord.views.channelsidebar.PrivateChannelSideBarActionsView
import com.discord.widgets.channels.WidgetChannelSidebarActionsViewModel
import com.discord.widgets.media.WidgetMedia
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.mediagroups.MediaViewer
import com.github.yutaplug.fixes.onboarding.PickRow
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

    override val fixChoices get() = listOf(look)
    override val fixOptions get() = listOf(leftTabs)

    /** Both are read each time the page opens. */
    override fun onChoiceChanged(choice: FixChoice) {}

    override fun onOptionChanged(option: FixOption) {}

    val hasLeftTabs get() = isOptionOn(leftTabs)

    var isGrid: Boolean
        get() = choiceOf(look) == GRID
        set(grid) = settings.setString(look.key, if (grid) GRID else LIST)

    /** The added buttons, by the row they're in. A button knows its row, so it's looked up by its tag. */
    private val rows = WeakHashMap<LinearLayout, Boolean>()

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
            Hook { call ->
                if (!searchTap.isInstance(call.args[0])) return@Hook
                try {
                    val state = viewState.get(call.args[0]) as? WidgetChannelSidebarActionsViewModel.ViewState.Guild ?: return@Hook
                    val row = call.thisObject as LinearLayout
                    // A forum has no messages of its own, only its posts do.
                    if (state.isGuildForumChannel) remove(row) else show(row, state.channelId, "channel_sidebar_actions_pins")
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
            Hook { call ->
                if (!notificationsTap.isInstance(call.args[2])) return@Hook
                try {
                    show(call.thisObject as LinearLayout, channelOf.getLong(call.args[2]), "private_channel_sidebar_actions_search")
                } catch (e: Throwable) {
                    logger.error("Couldn't add the Media button", e)
                }
            },
        )
    }

    // region the button

    private fun show(row: LinearLayout, channelId: Long, after: String) {
        val button = row.findViewWithTag(TAG) ?: add(row, after) ?: return
        button.setOnClickListener { Utils.openPageWithProxy(it.context, ChannelMediaPage(this, channelId)) }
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
        // Five of the same width are too narrow for "Notifications": each gets what it needs and a bit of the rest.
        setWidths(row, ViewGroup.LayoutParams.WRAP_CONTENT)
        return button
    }

    private fun remove(row: LinearLayout) {
        val button = row.findViewWithTag<View>(TAG) ?: return
        row.removeView(button)
        setWidths(row, ViewGroup.LayoutParams.MATCH_PARENT)
        rows.remove(row)
    }

    private fun setWidths(row: LinearLayout, width: Int) {
        var i = 0
        while (i < row.childCount) {
            val button = row.getChildAt(i++)
            if (width == ViewGroup.LayoutParams.WRAP_CONTENT) {
                (button as? TextView)?.minWidth = 0
                button.minimumWidth = 0
            }
            val params = button.layoutParams ?: continue
            params.width = width
            button.layoutParams = params
        }
    }

    // endregion

    private companion object {
        const val TAG = "fixesChannelMedia"
        const val GRID = "grid"
        const val LIST = "list"
    }
}
