package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.discord.databinding.WidgetHomeBinding
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.github.yutaplug.fixes.Fix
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
            "or the channel's icon, name and the text under it.",
    ) {
    override val onlyOptions get() = true

    private val members =
        FixOption("topBarHideMembers", "Members button", "Swiping left still opens the member list.", false)
    private val search =
        FixOption("topBarHideSearch", "Search button", "The button that searches the channel's messages.", false)
    private val threads =
        FixOption("topBarHideThreads", "Threads button", "The button with the number of threads in the channel.", false)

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
        "The button that opens the channel list, with its unread count. Swiping right still opens the list, and the " +
            "back arrow in threads stays.",
        false,
    )
    private val unread =
        FixOption("topBarHideUnread", "Unread count", "The red number on the menu button.", false)
    private val icon =
        FixOption("topBarHideIcon", "Channel icon", "The icon before the name, or the picture in DMs.", false)
    private val name =
        FixOption("topBarHideName", "Channel name", "The name of the channel, thread or DM.", false)
    private val subtitle =
        FixOption("topBarHideSubtitle", "Text under the name", "The category or channel it's in, or a DM's status.", false)
    private val presence =
        FixOption("topBarHidePresence", "Online status", "The status dot next to the name in DMs.", false)

    override val fixOptions
        get() = listOf(members, search, threads, calls, menu, unread, icon, name, subtitle, presence)

    /** The names hidden so far: the one part Discord never shows again itself. Weak, they belong to their screens. */
    private val hiddenNames: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    override fun start(context: Context) {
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
        val hideUnread = hideMenu || isOptionOn(unread)
        if (menuItems.isEmpty() && titleParts.isEmpty() && !hideName && !hideUnread) return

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
                    for (item in menuItems) bar.menu.findItem(item)?.isVisible = false
                    if (hideUnread) home.unreadCountView.visibility = View.GONE
                    // In threads this is the back arrow, told apart by its description.
                    if (hideMenu && bar.navigationContentDescription == bar.context.getString(menuLabel)) {
                        bar.navigationIcon = null
                    }
                    val title = home.actionBarTitleLayout ?: return
                    for (part in titleParts) title.findViewById<View>(part)?.visibility = View.GONE
                    for (part in ownParts) title.findViewWithTag<View>(part)?.visibility = View.GONE
                    if (hideName) {
                        val view = title.findViewById<View>(nameId) ?: return
                        view.visibility = View.GONE
                        hiddenNames.add(view)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (view in ArrayList(hiddenNames)) view.visibility = View.VISIBLE
        hiddenNames.clear()
    }

    private fun id(name: String) = Utils.getResId(name, "id")
}
