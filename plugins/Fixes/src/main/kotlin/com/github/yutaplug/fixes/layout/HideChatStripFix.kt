package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.panels.OverlappingPanelsLayout
import com.discord.widgets.home.WidgetHome
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi

/**
 * The channel list and member list as wide as the screen, without the strip of chat next to them. Swiping and going
 * back work the same: Discord places the chat by the lists' real widths.
 *
 * Discord has the wide channel list itself, for when no channel is open. It picks that width each time the home screen
 * comes to the front, and when the list gets locked or unlocked. The member list only gets its width once, in the
 * panels' first layout.
 */
internal class HideChatStripFix :
    Fix(
        "HideChatStrip",
        "Hide chat next to open lists",
        "Makes the channel list and member list as wide as the screen when open, without the strip of chat at the side. " +
            "Swipe to get back to the chat. Wide screens keep the chat, since much of it fits next to the lists.",
    ) {
    private val channels = FixOption("hideChatStripChannels", "Channel list", "The list of servers and channels, and your DMs.", true)
    private val members = FixOption("hideChatStripMembers", "Member list", "The list on the other side of the chat.", true)

    override val fixOptions get() = listOf(channels, members)

    private val panelsId by lazy { Utils.getResId("overlapping_panels", "id") }
    private val membersId by lazy { Utils.getResId("panel_right", "id") }
    private val membersCardId by lazy { Utils.getResId("main_panel_right_rounded_container", "id") }

    private val type = OverlappingPanelsLayout::class.java
    private val listWidth by lazy { field("nonFullScreenSidePanelWidth") }
    private val listLock by lazy { field("startPanelLockState") }
    private val leftToRight by lazy { field("isLeftToRight") }

    private fun field(name: String) = type.getDeclaredField(name).apply { isAccessible = true }

    override fun start(context: Context) {
        val withChannels = isOptionOn(channels)
        val withMembers = isOptionOn(members)
        if (withChannels) patchChannels()
        if (withMembers) {
            patcher.patch(
                type.getDeclaredMethod("initPanels"),
                Hook { call ->
                    val panels = call.thisObject as OverlappingPanelsLayout
                    if (leavesStrip(panels)) widenMembers(panels)
                },
            )
        }
        inOpenScreens { panels ->
            if (leavesStrip(panels)) {
                if (withChannels) panels.setStartPanelUseFullPortraitWidth(true)
                if (withMembers) widenMembers(panels)
            }
        }
    }

    override fun stop(context: Context) = inOpenScreens { panels ->
        // On wide screens nothing was changed, and Tablet layout may have placed the lists.
        if (leavesStrip(panels)) {
            // Discord's own rule.
            panels.setStartPanelUseFullPortraitWidth(listLock.get(panels) == OverlappingPanelsLayout.LockState.OPEN)
            setMembers(panels, listWidth.getInt(panels), ThemeUi.dp(panels.context, MEMBERS_GAP))
        }
    }

    private fun patchChannels() {
        val setUp = Class.forName("com.discord.widgets.home.WidgetHome\$configureLeftPanel\$1")
        val home = setUp.getDeclaredField("this$0").apply { isAccessible = true }
        // The untyped one, which Rx calls: Android can inline the typed one, and the panels' own small methods.
        patcher.patch(
            setUp.getDeclaredMethod("invoke", Any::class.java),
            Hook { call ->
                val panels = panelsIn((home.get(call.thisObject) as WidgetHome).view) ?: return@Hook
                if (leavesStrip(panels)) panels.setStartPanelUseFullPortraitWidth(true)
            },
        )
    }

    private fun widenMembers(panels: OverlappingPanelsLayout) = setMembers(panels, ViewGroup.LayoutParams.MATCH_PARENT, 0)

    /** [gap] is the empty space Discord leaves on the member list's outer side, which looks lopsided at full width. */
    private fun setMembers(panels: OverlappingPanelsLayout, width: Int, gap: Int) {
        val list = panels.findViewById<View>(membersId) ?: return
        val size = list.layoutParams
        if (size.width != width) {
            size.width = width
            list.layoutParams = size
        }
        val card = list.findViewById<View>(membersCardId) ?: return
        val space = card.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val onRight = leftToRight.getBoolean(panels)
        space.setMargins(if (onRight) 0 else gap, space.topMargin, if (onRight) gap else 0, space.bottomMargin)
        card.layoutParams = space
    }

    private fun inOpenScreens(change: (OverlappingPanelsLayout) -> Unit) {
        Utils.mainThread.post {
            for (activity in OpenActivities.all()) {
                // Not decorView: at app start that would build the window before Discord sets it up.
                change(panelsIn(activity.window?.peekDecorView()) ?: continue)
            }
        }
    }

    private fun panelsIn(root: View?) = root?.findViewById<View>(panelsId) as? OverlappingPanelsLayout

    /** Not on tablets, unfolded phones and in landscape: there the chat is in use next to the lists. */
    private fun leavesStrip(panels: OverlappingPanelsLayout): Boolean {
        val window = panels.resources.displayMetrics.widthPixels
        return window - listWidth.getInt(panels) < ThemeUi.dp(panels.context, MIN_CHAT)
    }

    private companion object {
        /** In dp, the same as for Side panels on wide screens. */
        const val MIN_CHAT = 160

        /** In dp, from `WidgetHome.onViewBound`. */
        const val MEMBERS_GAP = 8
    }
}
