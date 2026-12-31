package com.github.yutaplug.fixes

import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.stores.StoreStream
import java.util.concurrent.atomic.AtomicLong

/** The open chats' message rows, for fixes that change a row only once, when it's made, or what rows are made from. */
internal object ChatRows {
    private val listId by lazy { Utils.getResId("chat_list_recycler", "id") }
    private val rebuilds = AtomicLong()

    /**
     * Has the open chat make its list from the messages again, which it does when the blocked messages you opened
     * change. No message has these ids. They take turns, so that two changes shortly after each other don't cancel each
     * other out.
     */
    fun rebuild() = StoreStream.getChat().toggleBlockedMessageGroup(1L + rebuilds.getAndIncrement() % 3L)

    /** Has the open chats make their rows again. Posted, so it's after hooks were added or removed. */
    fun remake() {
        Utils.mainThread.post {
            for (activity in OpenActivities.all()) {
                val list = activity.findViewById<View>(listId) as? RecyclerView ?: continue
                val adapter = list.adapter ?: continue
                val place = list.layoutManager?.onSaveInstanceState()
                // Drops every row, also the ones kept for reuse.
                list.adapter = adapter
                list.recycledViewPool.clear()
                if (place != null) list.layoutManager?.onRestoreInstanceState(place)
            }
        }
    }
}
