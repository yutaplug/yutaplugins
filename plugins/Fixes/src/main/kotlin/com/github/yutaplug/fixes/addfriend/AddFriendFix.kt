package com.github.yutaplug.fixes.addfriend

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import com.aliucord.patcher.Hook
import com.discord.utilities.simple_pager.SimplePager
import com.discord.widgets.friends.EmptyFriendsStateView
import com.discord.widgets.friends.WidgetFriendsAdd
import com.discord.widgets.friends.WidgetFriendsAddById
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi

/**
 * Newer Discord's Add Friend page, made of 126.21's own ([AddFriendPage]): no tags in its texts, a note to send with
 * the request, and your friend link to share or copy. Pending requests show their notes ([RequestNotes]).
 *
 * Its second tab, Nearby Scan, is left out, and the tabs with it: it finds people with Google's Nearby Messages,
 * which Google shut down in December 2023.
 */
internal class AddFriendFix :
    Fix(
        "FriendCodes",
        "New Add Friend page",
        "Add a note to a friend request, see the notes of pending ones, and share or copy a link that adds you as a " +
            "friend, like on newer Discord. The page no longer asks for a tag, and Nearby Scan is gone, since the Google " +
            "service it used was shut down.",
    ) {
    private var notes: RequestNotes? = null

    override fun start(context: Context) {
        notes = RequestNotes(logger).also { it.start(patcher) }
        patcher.patch(
            WidgetFriendsAdd::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    removeTabs(call.thisObject as WidgetFriendsAdd, call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't remove the Add Friend page's tabs", e)
                }
            },
        )
        patcher.patch(
            WidgetFriendsAddById::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    AddFriendPage(call.thisObject as WidgetFriendsAddById, logger).setUp()
                } catch (e: Throwable) {
                    logger.error("Couldn't set up the Add Friend page", e)
                }
            },
        )
        // The empty friends list and DM list, which suggest scanning for people nearby. Made once per screen.
        patcher.patch(
            EmptyFriendsStateView::class.java.getDeclaredConstructor(Context::class.java, AttributeSet::class.java),
            Hook { call ->
                (call.thisObject as View).findViewById<TextView>(ThemeUi.resourceId("subtitle", "id"))?.text =
                    "Try adding a friend with their username."
            },
        )
    }

    override fun stop(context: Context) {
        notes?.stop()
        notes = null
    }

    /** Leaves only the page for usernames. Runs before the pager has made any page, so Nearby Scan never starts. */
    private fun removeTabs(screen: WidgetFriendsAdd, root: View) {
        val pager = root.findViewById<SimplePager>(ThemeUi.resourceId("add_friend_view_pager", "id"))
        val title = screen.getString(ThemeUi.resourceId("username", "string"))
        pager.adapter = SimplePager.Adapter(
            screen.parentFragmentManager,
            SimplePager.Adapter.Item(title) { WidgetFriendsAddById() },
        )
        pager.findViewById<View>(ThemeUi.resourceId("action_bar_tabs", "id")).visibility = View.GONE
    }
}
