package com.github.yutaplug.fixes.messagegestures

import android.content.Context
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.list.WidgetChatList
import com.github.yutaplug.fixes.Fix
import java.util.WeakHashMap

/**
 * Swiping a message from right to left replies to it, or edits it when it's yours. Each chat list gets a
 * [MessageSwipe] once its screen is shown (`WidgetChatList.onViewBoundOrOnResume`, where Discord sets up the list).
 */
internal class SwipeToReplyFix :
    Fix(
        "SwipeToReplyAndEdit",
        "Swipe to reply and edit",
        "Swipe a message from right to left to reply to it, or to edit it when it's yours.",
    ) {
    private val swipes = WeakHashMap<RecyclerView, MessageSwipe>()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatList::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                val list = WidgetChatList.`access$getAdapter$p`(call.thisObject as WidgetChatList)?.recycler ?: return@Hook
                if (swipes.containsKey(list)) return@Hook
                swipes[list] = MessageSwipe(list).also { it.attach() }
            },
        )
    }

    override fun stop(context: Context) {
        for (swipe in swipes.values) swipe.detach()
        swipes.clear()
    }
}
