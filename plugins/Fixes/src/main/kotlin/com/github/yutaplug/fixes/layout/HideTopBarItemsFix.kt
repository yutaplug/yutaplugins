package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.databinding.WidgetHomeBinding
import com.discord.utilities.toolbar.ToolbarUtilsKt
import com.discord.views.channelsidebar.GuildChannelSideBarActionsView
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.dmheader.DmHeaderFix
import de.robv.android.xposed.XC_MethodHook
import java.util.Collections
import java.util.WeakHashMap

/**
 * Hides the parts of the bar above a chat that are picked on its page. Discord sets the whole bar up again each time
 * something in it changes (`WidgetHomeHeaderManager.configure`), so they're hidden right after that, behind every
 * other fix that changes the bar. What isn't picked comes back by itself with the next setup.
 */
internal class HideTopBarItemsFix :
    Fix(
        "NoBurnIn",
        "Hide top bar items",
        "Pick what to hide in the bar above a chat: the members, search, threads and call buttons, the menu button, " +
            "the channel's icon, name and the text under it, or the whole bar. Search can go in the side menu instead.",
    ) {
    override val onlyOptions get() = true

    private val members =
        FixOption("topBarHideMembers", "Members button", "Swiping left still opens the member list.", false)
    private val search =
        FixOption("topBarHideSearch", "Search button", "The button that searches the channel's messages.", false)
    private val threads =
        FixOption("topBarHideThreads", "Threads button", "The button with the number of threads in the channel.", false)
    private val sideSearch = FixOption(
        "topBarSideSearch",
        "Search in the side menu",
        "Puts Search in place of Threads in the menu you open by swiping left, in servers. Hold it to open the threads.",
        false,
    )

    /** The DM top bar option of Hide call buttons, which does the hiding. */
    private val calls = FixOption(
        "hideCallsDmHeader",
        "Call buttons",
        "The voice and video call buttons in DMs. The same option as DM top bar in Hide call buttons.",
        false,
        "HideCallButtons",
    )

    private val menu = FixOption(
        "topBarHideMenu",
        "Menu button",
        "The button that opens the channel list. Swiping right still opens the list, and the back arrow in threads " +
            "stays. Its unread count stays too, unless you hide it below, and tapping it opens the list.",
        false,
    )
    private val unread =
        FixOption("topBarHideUnread", "Unread count", "The red number of unread mentions.", false)
    private val icon =
        FixOption("topBarHideIcon", "Channel icon", "The icon before the name, or the picture in DMs.", false)
    private val name =
        FixOption("topBarHideName", "Channel name", "The name of the channel, thread or DM.", false)
    private val subtitle =
        FixOption("topBarHideSubtitle", "Text under the name", "The category or channel it's in, or a DM's status.", false)
    private val presence =
        FixOption("topBarHidePresence", "Online status", "The status dot next to the name in DMs.", false)

    private val wholeBar = FixOption(
        "topBarHideWhole",
        "The whole bar",
        "Hides the bar itself, so the chat starts at the top of the screen. Swiping still opens the channel and member lists.",
        false,
    )

    private val countSpot = FixChoice(
        "topBarUnreadSpot",
        "Unread count's place",
        "Where the unread count goes while the menu button is hidden: before the channel's icon, or on the icon's corner.",
        listOf("Before the channel icon" to SPOT_BEFORE, "On the channel icon" to SPOT_ON_ICON),
        SPOT_BEFORE,
    )

    override val fixChoices get() = listOf(countSpot)

    override val fixOptions
        get() = listOf(wholeBar, members, search, sideSearch, threads, calls, menu, unread, icon, name, subtitle, presence)

    /** The names hidden so far: the one part Discord never shows again itself. Weak, they belong to their screens. */
    private val hiddenNames: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    /** The bars hidden whole, shown again on stop. */
    private val hiddenBars: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    private var unreadSpot: UnreadCountSpot? = null

    /** Whether the side menu has Search now. */
    private var searchInSideMenu = false

    override fun start(context: Context) {
        searchInSideMenu = isOptionOn(sideSearch)
        if (searchInSideMenu) patchSideMenu()
        val menuItems = ArrayList<Int>()
        if (isOptionOn(members)) menuItems.add(id("menu_chat_side_panel"))
        if (isOptionOn(search)) menuItems.add(id("menu_chat_search"))
        if (isOptionOn(threads)) menuItems.add(id("menu_chat_thread_browser"))
        val titleParts = ArrayList<Int>()
        if (isOptionOn(icon)) titleParts.add(id("toolbar_icon"))
        if (isOptionOn(subtitle)) titleParts.add(id("toolbar_title_subtext"))
        if (isOptionOn(presence)) titleParts.add(id("toolbar_presence"))
        // The DM header profile fix draws its picture and status over Discord's icon and subtitle.
        val ownParts = ArrayList<String>()
        if (isOptionOn(icon)) ownParts.add(DmHeaderFix.AVATAR)
        if (isOptionOn(subtitle)) ownParts.add(DmHeaderFix.STATUS)
        val hideName = isOptionOn(name)
        val hideMenu = isOptionOn(menu)
        val hideUnread = isOptionOn(unread)
        val hideWhole = isOptionOn(wholeBar)
        if (menuItems.isEmpty() && titleParts.isEmpty() && !hideName && !hideMenu && !hideUnread && !hideWhole) return
        val wholeId = id("action_bar_toolbar_layout")
        val spot = if (hideMenu && !hideUnread) UnreadCountSpot(id("toolbar_icon")) else null
        unreadSpot = spot
        val onIcon = choiceOf(countSpot) == SPOT_ON_ICON

        val nameId = id("toolbar_title")
        val menuLabel = Utils.getResId("toggle_drawer", "string")
        patcher.patch(
            WidgetHomeHeaderManager::class.java.getDeclaredMethod(
                "configure",
                WidgetHome::class.java,
                WidgetHomeModel::class.java,
                WidgetHomeBinding::class.java,
            ),
            // The highest priority's after-hook runs last.
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val home = param.args[0] as WidgetHome
                    val bar = home.toolbar ?: return
                    if (hideWhole) {
                        // Discord never shows or hides this bar itself; the chat below is attached to it and moves up.
                        var view: View? = bar
                        while (view != null && view.id != wholeId) view = view.parent as? View
                        if (view != null) {
                            view.visibility = View.GONE
                            hiddenBars.add(view)
                        }
                    }
                    for (item in menuItems) bar.menu.findItem(item)?.isVisible = false
                    if (hideUnread) home.unreadCountView.visibility = View.GONE
                    // In threads this is the back arrow, told apart by its description.
                    val menuHidden = hideMenu && bar.navigationContentDescription == bar.context.getString(menuLabel)
                    if (menuHidden) {
                        ToolbarUtilsKt.getNavigationIconView(bar)?.let(::settle)
                        bar.navigationIcon = null
                    }
                    val title = home.actionBarTitleLayout ?: return
                    for (part in titleParts) title.findViewById<View>(part)?.visibility = View.GONE
                    for (part in ownParts) title.findViewWithTag<View>(part)?.visibility = View.GONE
                    if (spot != null) {
                        val count = home.unreadCountView
                        // Forums have a bar of their own, without the count.
                        val inBar = bar.parent?.parent === count.parent
                        if (menuHidden && inBar && count.visibility == View.VISIBLE) {
                            spot.show(title, count, onIcon) { home.panelLayout.openStartPanel() }
                        } else {
                            spot.release(title)
                        }
                    }
                    if (hideName) {
                        val view = title.findViewById<View>(nameId) ?: return
                        view.visibility = View.GONE
                        hiddenNames.add(view)
                    }
                }
            },
        )
    }

    /**
     * The side menu's first button is Search or Threads: 126.21 has Search there on small screens and in forums only.
     * It sets the button up itself either way, so it's just told to make it Search.
     */
    private fun patchSideMenu() {
        val buttonId = id("channel_sidebar_actions_search_or_threads")
        patcher.patch(
            GuildChannelSideBarActionsView::class.java.declaredMethods.single { it.name == "a" && it.parameterTypes.size == 9 },
            PreHook { call ->
                val button = (call.thisObject as View).findViewById<View>(buttonId) ?: return@PreHook
                if (call.args[SHOWS_SEARCH] == true) {
                    button.setOnLongClickListener(null)
                    return@PreHook
                }
                call.args[SHOWS_SEARCH] = true
                val openThreads = call.args[OPEN_THREADS]
                button.setOnLongClickListener { held ->
                    // The button can outlive the option, until Discord sets it up again.
                    if (searchInSideMenu) tap(openThreads, held)
                    searchInSideMenu
                }
            },
        )
    }

    /** Runs one of Discord's tap actions. By reflection: they can't be cast to a Kotlin function. */
    private fun tap(action: Any, view: View) {
        try {
            action.javaClass.getMethod("invoke", Any::class.java).invoke(action, view)
        } catch (e: Throwable) {
            logger.error("Couldn't open the threads", e)
        }
    }

    /**
     * Lays the menu button out before it's taken away. Discord has just left a listener on it that places the count at
     * its next layout, which never comes while it's hidden, so they would pile up with every change in the bar.
     */
    private fun settle(button: View) {
        if (!button.isLayoutRequested) return
        button.measure(
            View.MeasureSpec.makeMeasureSpec(button.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(button.height, View.MeasureSpec.EXACTLY),
        )
        button.layout(button.left, button.top, button.right, button.bottom)
    }

    override fun stop(context: Context) {
        searchInSideMenu = false
        unreadSpot?.clear()
        unreadSpot = null
        for (view in ArrayList(hiddenNames)) view.visibility = View.VISIBLE
        hiddenNames.clear()
        for (view in ArrayList(hiddenBars)) view.visibility = View.VISIBLE
        hiddenBars.clear()
    }

    private fun id(name: String) = Utils.getResId(name, "id")

    private companion object {
        /** Arguments of the side menu's setup: what opens the threads, and whether its first button is Search. */
        const val OPEN_THREADS = 1
        const val SHOWS_SEARCH = 8

        const val SPOT_BEFORE = "before"
        const val SPOT_ON_ICON = "icon"
    }
}
