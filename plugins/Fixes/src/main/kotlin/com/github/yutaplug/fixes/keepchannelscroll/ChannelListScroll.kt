package com.github.yutaplug.fixes.keepchannelscroll

import android.content.Context
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.utilities.mg_recycler.MGRecyclerAdapterSimple
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.SafeSettings
import com.google.android.material.appbar.AppBarLayout
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * 126.21 opens every server's channel list at the top, or wherever the last server's list was. This remembers how far
 * each server's list was scrolled, across restarts too, and opens it there again: at the channel that was at the top,
 * or at the same row if that channel is gone.
 */
internal class ChannelListScroll :
    Fix(
        "KeepChannelScroll",
        "Keep channel list scroll",
        "Remembers how far each server's channel list was scrolled, even after restarting, and opens it there again.",
    ) {
    /**
     * Where each server's list was, by server id, as `row,offset,channel key`: kept in the standalone plugin's own
     * settings file, in its format, so its saved places still work.
     */
    private val places by lazy { SafeSettings("KeepChannelScroll") }

    /**
     * Each screen's watch. Weak: the watch holds the screen's adapter, whose listeners hold the screen, and the list and
     * adapter keep it alive themselves (as their scroll listener and data observer) for as long as they're shown.
     */
    private val lists = WeakHashMap<WidgetChannelsList, WeakReference<ListWatch>>()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call -> watch(call.thisObject as WidgetChannelsList) },
        )
        // Before Discord shows the next server: the rows on screen are still the last server's.
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            PreHook { call ->
                val watch = watch(call.thisObject as WidgetChannelsList) ?: return@PreHook
                val server = (call.args[0] as WidgetChannelListModel).selectedGuild?.id
                if (server != watch.server) watch.switchTo(server)
            },
        )
    }

    override fun stop(context: Context) {
        for (ref in lists.values) ref.get()?.end()
        lists.clear()
    }

    /** The watch on [screen]'s list, made anew when Discord made a new list or adapter. */
    private fun watch(screen: WidgetChannelsList): ListWatch? {
        val list = screen.view?.findViewById<RecyclerView>(Utils.getResId("channels_list", "id")) ?: return null
        val adapter = list.adapter as? MGRecyclerAdapterSimple<*> ?: return null
        val current = lists[screen]?.get()
        if (current != null && current.list === list && current.adapter === adapter) return current
        current?.end()
        return ListWatch(list, adapter).also { lists[screen] = WeakReference(it) }
    }

    /** One channel list: saves its place when it stops scrolling, and goes back to the next server's once it's filled. */
    private inner class ListWatch(val list: RecyclerView, val adapter: MGRecyclerAdapterSimple<*>) :
        RecyclerView.AdapterDataObserver() {
        var server: Long? = null

        /** The server whose place still has to be gone back to, once its rows are in. */
        private var pending: Long? = null

        private val goBack = Runnable {
            val id = pending ?: return@Runnable
            if (adapter.itemCount == 0) return@Runnable
            pending = null
            goTo(id)
        }

        private val saver = object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(view: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) saveNow()
            }
        }

        init {
            adapter.registerAdapterDataObserver(this)
            list.addOnScrollListener(saver)
        }

        fun switchTo(next: Long?) {
            saveNow()
            server = next
            pending = next
        }

        fun end() {
            try {
                adapter.unregisterAdapterDataObserver(this)
            } catch (_: IllegalStateException) {
            }
            list.removeOnScrollListener(saver)
            list.removeCallbacks(goBack)
        }

        // A server's rows come later, from a diff on another thread; go back once they're in.
        override fun onChanged() = later()

        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = later()

        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = later()

        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = later()

        override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) = later()

        private fun later() {
            if (pending == null) return
            list.removeCallbacks(goBack)
            list.post(goBack)
        }

        /** Not while the list still waits to go back: it would save the last server's rows as this one's place. */
        private fun saveNow() {
            val id = server ?: return
            if (pending == id) return
            val layout = list.layoutManager as? LinearLayoutManager ?: return
            val row = layout.findFirstVisibleItemPosition()
            if (row == RecyclerView.NO_POSITION) return
            val offset = (layout.findViewByPosition(row)?.top ?: 0) - list.paddingTop
            val rows = adapter.internalData
            val key = if (row < rows.size) rows[row].key ?: "" else ""
            places.setString(id.toString(), "$row,$offset,$key")
        }

        private fun goTo(id: Long) {
            val layout = list.layoutManager as? LinearLayoutManager ?: return
            val saved = places.getString(id.toString(), null) ?: return
            val parts = saved.split(",", limit = 3)
            if (parts.size != 3) return
            val rows = adapter.internalData
            if (rows.isEmpty()) return
            var row = -1
            if (parts[2].isNotEmpty()) {
                var index = 0
                while (index < rows.size && row < 0) {
                    if (rows[index].key == parts[2]) row = index
                    index++
                }
            }
            if (row < 0) row = Math.min(Math.max(parts[0].toIntOrNull() ?: 0, 0), rows.size - 1)
            // Discord opens a server with its banner expanded; it belongs folded when the list isn't at the top.
            if (row > 0) {
                (list.parent as? View)?.findViewById<AppBarLayout>(Utils.getResId("app_bar_layout", "id"))?.setExpanded(false, false)
            }
            layout.scrollToPositionWithOffset(row, parts[1].toIntOrNull() ?: 0)
        }
    }
}
