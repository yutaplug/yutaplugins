package com.github.yutaplug.fixes.channelmedia

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.yutaplug.fixes.ThemeUi

/** One tab's list, as a grid or a list, which gets more as it's scrolled. */
internal class MediaList(context: Context, private val search: MediaSearch, private val tools: CellTools, private var asGrid: Boolean) {
    private val media = search.tab == MediaTab.MEDIA
    private val rows = Rows()
    private val manager = GridLayoutManager(context, across(context))

    val view = RecyclerView(context)

    init {
        manager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            // What's under the last one has a row for itself.
            override fun getSpanSize(position: Int): Int = if (position < rows.shown) 1 else manager.spanCount
        }
        view.layoutManager = manager
        view.adapter = rows
        // More of them just appears.
        view.itemAnimator = null
        view.clipToPadding = false
        view.addItemDecoration(Gaps())
        fit()
        view.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = moreNearEnd()
        })
        search.onChange = { update() }
        rows.catchUp()
        // Also gets the first ones.
        search.more()
    }

    /** Changes between grid and list, at the same place. */
    @SuppressLint("NotifyDataSetChanged")
    fun showAs(grid: Boolean) {
        if (asGrid == grid) return
        asGrid = grid
        val first = manager.findFirstVisibleItemPosition()
        manager.spanCount = across(view.context)
        fit()
        view.recycledViewPool.clear()
        rows.notifyDataSetChanged()
        if (first > 0) manager.scrollToPosition(first)
        view.post(::moreNearEnd)
    }

    /** Draws [found] again: its spoiler was opened. */
    fun redraw(found: Found) {
        val place = search.items.indexOf(found)
        if (place >= 0 && place < rows.shown) rows.notifyItemChanged(place)
    }

    /** Draws those on screen again whose spoiler was opened somewhere else. */
    fun redrawOpened() {
        var i = 0
        while (i < view.childCount) {
            val cell = view.getChildViewHolder(view.getChildAt(i++)) as? FoundCell ?: continue
            if (cell.isOutdated && cell.adapterPosition >= 0) rows.notifyItemChanged(cell.adapterPosition)
        }
    }

    fun close() {
        search.onChange = null
        view.adapter = null
    }

    private fun update() {
        rows.catchUp()
        view.post(::moreNearEnd)
    }

    private fun moreNearEnd() {
        val last = manager.findLastVisibleItemPosition()
        if (last >= 0 && last >= rows.itemCount - 1 - manager.spanCount * ROWS_AHEAD) search.more()
    }

    private fun across(context: Context): Int = if (!asGrid) 1 else if (media) tilesAcross(context) else cardsAcross(context)

    private fun fit() {
        // With the gaps around the outer ones, 16dp on all sides, like newer Discord.
        val side = if (!asGrid) 0 else ThemeUi.dp(view.context, if (media) 14 else 12)
        view.setPadding(side, if (asGrid) side else ThemeUi.dp(view.context, 4), side, side)
        view.invalidateItemDecorations()
    }

    private inner class Gaps : RecyclerView.ItemDecoration() {
        private val tile = ThemeUi.dp(view.context, 2)
        private val card = ThemeUi.dp(view.context, 4)

        override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
            val gap = if (!asGrid) 0 else if (media) tile else card
            outRect.set(gap, gap, gap, gap)
        }
    }

    private inner class Rows : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        /** How many are in the list now, and whether something is under them. */
        var shown = 0
            private set
        private var hasEnd = true

        fun catchUp() {
            val before = shown
            val hadEnd = hasEnd
            shown = search.items.size
            hasEnd = shown == 0 || search.state != MediaSearch.State.DONE
            if (shown > before) notifyItemRangeInserted(before, shown - before)
            if (hadEnd && hasEnd) {
                notifyItemChanged(shown)
            } else if (hadEnd) {
                notifyItemRemoved(shown)
            } else if (hasEnd) {
                notifyItemInserted(shown)
            }
            // Android keeps what's on screen in its place, which is only the loading row before the first ones come:
            // the list would open scrolled down to it.
            if (before == 0 && shown > 0) manager.scrollToPosition(0)
        }

        override fun getItemCount() = if (hasEnd) shown + 1 else shown

        override fun getItemViewType(position: Int) = when {
            position >= shown -> END
            media -> if (asGrid) TILE else LARGE
            else -> if (asGrid) CARD else ROW
        }

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val context = parent.context
            val cell = when (type) {
                TILE -> TileCell(context, tools)
                LARGE -> LargeCell(context, tools)
                CARD -> CardCell(context, tools)
                ROW -> RowCell(context, tools)
                else -> return EndCell(context, search)
            }
            cell.itemView.layoutParams =
                RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            return cell
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder is EndCell) holder.show() else (holder as FoundCell).bind(search.items[position])
        }
    }

    companion object {
        private const val END = 0
        private const val TILE = 1
        private const val LARGE = 2
        private const val CARD = 3
        private const val ROW = 4

        /** Rows from the end at which more is loaded. */
        private const val ROWS_AHEAD = 4

        fun tilesAcross(context: Context): Int = Math.max(3, context.resources.configuration.screenWidthDp / 130)

        fun cardsAcross(context: Context): Int = Math.max(2, context.resources.configuration.screenWidthDp / 200)
    }
}
