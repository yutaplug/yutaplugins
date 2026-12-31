package com.github.yutaplug.fixes

import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils

/** The open chats' message rows, for fixes that change a row only once, when it's made. */
internal object ChatRows {
    private val listId by lazy { Utils.getResId("chat_list_recycler", "id") }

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
