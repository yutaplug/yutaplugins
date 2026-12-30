package com.github.yutaplug.fixes.pingcorners

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities

/**
 * Discord draws an outline in the channel list's background color around a channel's number of pings, outside of the
 * number's view, which cuts it off but for its four corners. They can't be seen until the row has another color, so
 * when it's the open channel or pressed. The number gets Discord's plain red circle instead, in the same red.
 *
 * Runs once per row made, not each time one is drawn.
 */
internal class PingCornersFix :
    Fix(
        "PingCorners",
        "Corners on ping badges",
        "Removes the dark corners around the number of pings on the highlighted channel in the channel list.",
    ) {
    private val listId by lazy { Utils.getResId("channels_list", "id") }
    private val circle by lazy { Utils.getResId("drawable_circle_red", "drawable") }

    /** The number in text and voice channels' rows, in threads' and in DMs'. */
    private val channelId by lazy { Utils.getResId("channels_item_channel_mentions", "id") }
    private val threadId by lazy { Utils.getResId("channels_item_thread_mentions", "id") }
    private val dmId by lazy { Utils.getResId("channels_list_item_private_mentions", "id") }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsListAdapter::class.java.getDeclaredMethod("onCreateViewHolder", ViewGroup::class.java, Integer.TYPE),
            Hook { call ->
                val row = call.result as? RecyclerView.ViewHolder ?: return@Hook
                val number = when (row) {
                    is WidgetChannelsListAdapter.ItemChannelText, is WidgetChannelsListAdapter.ItemChannelVoice -> channelId
                    is WidgetChannelsListAdapter.ItemChannelThread -> threadId
                    is WidgetChannelsListAdapter.ItemChannelPrivate -> dmId
                    else -> return@Hook
                }
                if (circle != 0) row.itemView.findViewById<View>(number)?.setBackgroundResource(circle)
            },
        )
        remakeRows()
    }

    override fun stop(context: Context) = remakeRows()

    /** Makes the rows of a list that's already open again. Posted, so after the hook was added or removed. */
    private fun remakeRows() {
        Utils.mainThread.post {
            for (activity in OpenActivities.all()) {
                val list = activity.findViewById<View>(listId) as? RecyclerView ?: continue
                val adapter = list.adapter ?: continue
                val place = list.layoutManager?.onSaveInstanceState()
                list.adapter = adapter
                list.recycledViewPool.clear()
                if (place != null) list.layoutManager?.onRestoreInstanceState(place)
            }
        }
    }
}
