package com.github.yutaplug.fixes.modernlayout

import android.view.View
import android.view.ViewGroup
import androidx.core.widget.NestedScrollView
import com.discord.widgets.tabs.NavigationTab
import com.github.yutaplug.fixes.ThemeUi
import java.lang.ref.WeakReference

/**
 * Lets the friends list, your mentions and your settings go on behind the floating bar ([bar]), like the lists on the
 * home screen do by themselves. Discord ends those pages where the bar starts, which left a dark box around the card.
 */
internal class PagesBehind(private val bar: View) {
    /** What's added under the end of what [view] shows, so its last row can be scrolled to above the bar. */
    private class Room(view: View, var height: Int) {
        val view = WeakReference(view)
    }

    private val rooms = ArrayList<Room>()
    private val friends = BehindLists(bar, "widget_tabs_host_friends", "friends_list_recycler")
    private val mentions = BehindLists(bar, "widget_tabs_host_mentions", "user_mentions_list")
    private val settings = BehindLists(bar, "widget_tabs_host_user_settings", null)

    /** What [tab]'s page is on, or null for the home screen. */
    fun of(tab: Any?): BehindLists? = when (tab) {
        NavigationTab.FRIENDS -> friends
        NavigationTab.MENTIONS -> mentions
        NavigationTab.SETTINGS -> settings
        else -> null
    }

    private fun find(name: String): View? = (bar.parent as? View)?.findViewById(ThemeUi.resourceId(name, "id"))

    /** After Discord has ended the page of [tab] above the bar, which is [height] tall. */
    fun reach(tab: Any?, height: Int) {
        if (of(tab) == null) return
        // Above the keyboard they still have to end, or it would cover them. The bar has room for it over the card then.
        val behind = bar.paddingTop == 0
        val host = find("widget_tabs_host_nav_host") ?: return
        val params = host.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val margin = if (behind) 0 else height
        if (params.bottomMargin != margin) {
            params.bottomMargin = margin
            host.layoutParams = params
        }
        val room = if (behind) height else 0
        when (tab) {
            NavigationTab.FRIENDS -> eachIn(find("friends_list_flipper")) { makeRoom(it, room) }
            NavigationTab.MENTIONS -> find("user_mentions_list")?.let { makeRoom(it, room) }
            // Discord's rows, and the matches of Settings search.
            NavigationTab.SETTINGS -> eachIn((find("widget_tabs_host_user_settings") as? ViewGroup)?.getChildAt(0)) { view ->
                if (view is NestedScrollView) view.getChildAt(0)?.let { makeRoom(it, room) }
            }
        }
    }

    private inline fun eachIn(group: View?, run: (View) -> Unit) {
        if (group !is ViewGroup) return
        var i = 0
        while (i < group.childCount) run(group.getChildAt(i++))
    }

    private fun makeRoom(view: View, height: Int) {
        var room: Room? = null
        var i = rooms.size - 1
        while (i >= 0) {
            val known = rooms[i].view.get()
            if (known == null) rooms.removeAt(i) else if (known === view) room = rooms[i]
            i--
        }
        val before = room?.height ?: 0
        if (before == height) return
        view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom - before + height)
        if (room == null) rooms.add(Room(view, height)) else room.height = height
    }

    /** Discord sets where the pages end itself at its next update. */
    fun undo() {
        for (room in rooms) {
            val view = room.view.get() ?: continue
            view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom - room.height)
        }
        rooms.clear()
    }
}
