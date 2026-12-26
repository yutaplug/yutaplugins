package com.github.yutaplug.fixes.logs

import androidx.recyclerview.widget.RecyclerView
import com.discord.utilities.mg_recycler.MGRecyclerAdapterSimple
import java.lang.ref.WeakReference

/**
 * Tells [report] what a list really shows, each time that changes. Discord works out a list's new rows on another
 * thread and keeps the old ones on screen until they're ready, so what it was asked to show can differ from this.
 *
 * [describe] gets the new rows and stops at the first one that says whose they are; null means none does.
 */
internal class DrawnRows(private val describe: (List<*>) -> String?, private val report: (String) -> Unit) {
    /** Weak: the list keeps its adapter, and the adapter its observer, for as long as they're shown. */
    private var watch: WeakReference<Watch>? = null
    private var last: String? = null

    /** Follows [adapter] from now on, instead of the one before it. */
    fun follow(adapter: MGRecyclerAdapterSimple<*>) {
        val current = watch?.get()
        if (current?.adapter === adapter) return
        current?.end()
        watch = WeakReference(Watch(adapter))
    }

    fun stop() {
        watch?.get()?.end()
        watch = null
        last = null
    }

    private inner class Watch(val adapter: MGRecyclerAdapterSimple<*>) : RecyclerView.AdapterDataObserver() {
        private var rows: List<*>? = null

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
            rows = now
            val shown = describe(now) ?: if (now.isEmpty()) "nothing" else "other rows"
            if (shown == last) return
            last = shown
            report(shown)
        }
    }
}
