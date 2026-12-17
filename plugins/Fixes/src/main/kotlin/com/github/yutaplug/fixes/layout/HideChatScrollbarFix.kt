package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.list.WidgetChatList
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities

/**
 * Hides the scrollbar at the side of a chat. Discord only turns it on in the chat list's layout, so it's turned off
 * once for each chat screen made, and right away in the ones already open.
 */
internal class HideChatScrollbarFix :
    Fix(
        "HideChatScrollbar",
        "Hide chat scrollbar",
        "Hides the scrollbar that shows at the side of a chat while you scroll.",
    ) {
    private val listId by lazy { Utils.getResId("chat_list_recycler", "id") }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatList::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                (call.args[0] as View).findViewById<View>(listId)?.isVerticalScrollBarEnabled = false
            },
        )
        showInOpenChats(false)
    }

    override fun stop(context: Context) = showInOpenChats(true)

    private fun showInOpenChats(shown: Boolean) = Utils.mainThread.post {
        for (activity in OpenActivities.all()) {
            activity.findViewById<View>(listId)?.isVerticalScrollBarEnabled = shown
        }
    }.let {}
}
