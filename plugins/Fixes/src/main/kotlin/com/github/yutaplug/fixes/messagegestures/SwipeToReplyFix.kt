package com.github.yutaplug.fixes.messagegestures

import android.content.Context
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.list.WidgetChatList
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Swiping a message from right to left replies to it; swiping your own one further edits it (or a short swipe
 * already does, with [instantEdit]). Each chat list gets a [MessageSwipe] once its screen is shown
 * (`WidgetChatList.onViewBoundOrOnResume`, where Discord sets up the list).
 */
internal class SwipeToReplyFix :
    Fix(
        "SwipeToReplyAndEdit",
        "Swipe to reply and edit",
        "Swipe a message from right to left to reply to it. Swipe your own message further to edit it.",
    ) {
    private val instantEdit = FixOption(
        "swipeInstantEdit",
        "Edit own messages right away",
        "A short swipe on your own message edits it instead of replying.",
        false,
    )

    private val ownOnly = FixOption(
        "swipeOwnOnly",
        "Only my own messages",
        "Only your own messages can be swiped (to reply, or further to edit); other people's are left alone.",
        false,
    )

    override val fixOptions get() = listOf(instantEdit, ownOnly)

    /** Held weakly: a swipe holds its list (the key), and the list holds the swipe as long as it lives. */
    private val swipes = WeakHashMap<RecyclerView, WeakReference<MessageSwipe>>()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatList::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                val list = WidgetChatList.`access$getAdapter$p`(call.thisObject as WidgetChatList)?.recycler ?: return@Hook
                if (swipes.containsKey(list)) return@Hook
                swipes[list] = WeakReference(MessageSwipe(list, { isOptionOn(instantEdit) }, { isOptionOn(ownOnly) }).also { it.attach() })
            },
        )
    }

    override fun stop(context: Context) {
        for (swipe in ArrayList(swipes.values)) swipe.get()?.detach()
        swipes.clear()
    }
}
