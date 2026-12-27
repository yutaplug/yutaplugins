package com.github.yutaplug.fixes.dmlist

import android.content.Context
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.patcher.Hook
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemCategory
import com.discord.widgets.channels.list.items.ChannelListItemPrivate
import com.github.yutaplug.fixes.Fix
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * The DM list has nothing fixed above its first DM, and Android keeps the first visible row where it is when the list
 * changes. So each DM that moves to the top because of a new message ends up above the screen, and the list looks
 * scrolled down by one more row. DMs also share their list with the servers' channels, which only goes back to the top
 * for servers with a banner: coming from a server, the DMs opened as far down as that server's channels were.
 *
 * Here a DM list that's at the top stays there when DMs move, and DMs opened from a server start at the top.
 */
internal class DmListTopFix :
    Fix(
        "DmListTop",
        "DM list scroll",
        "The DM list stays at the top when a new message moves a DM up, and opens at the top when you come from a " +
            "server, instead of being scrolled down.",
    ) {
    /** Each screen's watch. Weak: the watch holds the screen's adapter, which keeps it alive as its observer. */
    private val watches = WeakHashMap<WidgetChannelsList, WeakReference<RowWatch>>()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            Hook { call -> watch(call.thisObject as WidgetChannelsList) },
        )
    }

    override fun stop(context: Context) {
        for (ref in ArrayList(watches.values)) ref.get()?.end()
        watches.clear()
    }

    private fun watch(screen: WidgetChannelsList) {
        val adapter = WidgetChannelsList.`access$getAdapter$p`(screen)
        val current = watches[screen]?.get()
        if (current?.adapter === adapter) return
        current?.end()
        watches[screen] = WeakReference(RowWatch(adapter))
    }

    /** Looks at the list once each time its rows change, before they're laid out. */
    private class RowWatch(val adapter: WidgetChannelsListAdapter) : RecyclerView.AdapterDataObserver() {
        private var rows: List<ChannelListItem> = adapter.internalData
        private var showedDms = hasDms(rows)

        init {
            adapter.registerAdapterDataObserver(this)
        }

        fun end() {
            try {
                adapter.unregisterAdapterDataObserver(this)
            } catch (_: IllegalStateException) {
            }
        }

        override fun onChanged() = update()

        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = update()

        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = update()

        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = update()

        override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) = update()

        private fun update() {
            val now = adapter.internalData
            // One update tells of each of its changes, all with the same new rows.
            if (now === rows) return
            val hadRows = rows.isNotEmpty()
            rows = now
            val wasDms = showedDms
            showedDms = hasDms(now)
            // The first rows of a new screen: Android puts that one back where it was itself.
            if (!showedDms || !hadRows) return
            val layout = adapter.recycler.layoutManager as? LinearLayoutManager ?: return
            // The views are still the old rows here, so this is where the list was before the change.
            if (!wasDms || layout.findFirstCompletelyVisibleItemPosition() == 0) layout.scrollToPosition(0)
        }

        /** Whether it's the DM list. Favorites can have DMs too, but in categories, and those don't move by themselves. */
        private fun hasDms(items: List<ChannelListItem>): Boolean {
            for (item in items) {
                if (item is ChannelListItemCategory) return false
                if (item is ChannelListItemPrivate) return true
            }
            return false
        }
    }
}
