package com.github.yutaplug.fixes.frecents

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import com.discord.widgets.chat.input.gifpicker.GifAdapter
import com.discord.widgets.chat.input.gifpicker.GifAdapterItem
import com.github.yutaplug.fixes.ThemeUi

/**
 * Lays out the Favorites category's GIFs, instead of Android's staggered grid. That one works out places while
 * scrolling: when the list changed in between (fresh links or stills came), it filled the columns differently on the
 * way back up, and then pulled the column next to a tall GIF to the top of the screen, so the GIFs moved around. It
 * also kept every GIF next to a tall one loaded for as long as that was on screen, which lagged.
 *
 * Here every GIF has a fixed place ([GifPlaces]), and only the ones on screen have a view.
 */
internal class GifGridLayout private constructor(private val columns: Int, private val gap: Int) : RecyclerView.LayoutManager() {
    private var places = GifPlaces(IntArray(0), columns, gap)
    private var placed: List<*>? = null
    private var placedWidth = 0
    private var tileWidth = 0
    private var scrolled = 0

    /** The GIFs that have a view, only used within [fill]. */
    private val shown = java.util.BitSet()

    override fun generateDefaultLayoutParams() =
        RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    override fun canScrollVertically() = true

    override fun onLayoutChildren(recycler: RecyclerView.Recycler, state: RecyclerView.State) {
        place()
        if (places.count == 0 || places.count != state.itemCount) {
            removeAndRecycleAllViews(recycler)
            if (places.count == 0) scrolled = 0
            return
        }
        scrolled = Math.max(0, Math.min(scrolled, furthest()))
        detachAndScrapAttachedViews(recycler)
        fill(recycler)
    }

    /** Works the places out again, only when the GIFs or the width changed. */
    private fun place() {
        val adapter = mRecyclerView?.adapter as? GifAdapter
        val items = if (adapter == null) emptyList<Any?>() else itemsOf.get(adapter) as List<*>
        val room = width - paddingLeft - paddingRight
        if (items === placed && room == placedWidth) return
        val before = tileWidth
        tileWidth = Math.max(1, (room - (columns - 1) * gap) / columns)
        val heights = IntArray(items.size)
        var i = 0
        while (i < heights.size) {
            val gif = (items[i] as? GifAdapterItem.GifItem)?.gif
            val known = gif != null && gif.width > 0 && gif.height > 0
            heights[i] = if (known) Math.max(1L, tileWidth.toLong() * gif!!.height / gif.width).toInt() else tileWidth
            i++
        }
        places = GifPlaces(heights, columns, gap)
        // Tiles of another width are as much taller: this stays at about the same GIFs.
        if (before > 0 && before != tileWidth) scrolled = (scrolled.toLong() * tileWidth / before).toInt()
        placed = items
        placedWidth = room
    }

    private fun furthest() = Math.max(0, paddingTop + places.height + paddingBottom - height)

    override fun scrollVerticallyBy(dy: Int, recycler: RecyclerView.Recycler, state: RecyclerView.State): Int {
        if (childCount == 0) return 0
        val to = Math.max(0, Math.min(scrolled + dy, furthest()))
        val moved = to - scrolled
        if (moved == 0) return 0
        scrolled = to
        offsetChildrenVertical(-moved)
        fill(recycler)
        return moved
    }

    /** Takes away the GIFs that are off the screen, and adds the ones that are on it. */
    private fun fill(recycler: RecyclerView.Recycler) {
        val from = scrolled - paddingTop
        val to = from + height
        shown.clear()
        var child = childCount - 1
        while (child >= 0) {
            val view = getChildAt(child--) ?: continue
            val position = getPosition(view)
            if (position >= 0 && position < places.count && places.isBetween(position, from, to)) {
                shown.set(position)
            } else {
                removeAndRecycleView(view, recycler)
            }
        }
        val end = places.firstFrom(to)
        var position = places.firstBelow(from)
        while (position < end) {
            if (places.isBetween(position, from, to) && !shown.get(position)) add(position, recycler)
            position++
        }
    }

    private fun add(position: Int, recycler: RecyclerView.Recycler) {
        val view = recycler.getViewForPosition(position)
        // In the list's order, which screen readers follow.
        var index = 0
        while (index < childCount && getPosition(getChildAt(index)!!) < position) index++
        addView(view, index)
        val tall = places.heightOf(position)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(tileWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(tall, View.MeasureSpec.EXACTLY),
        )
        val column = places.columnOf[position]
        val side = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) columns - 1 - column else column
        val left = paddingLeft + side * (tileWidth + gap)
        val top = paddingTop + places.tops[position] - scrolled
        layoutDecorated(view, left, top, left + tileWidth, top + tall)
    }

    /** The next GIF in the direction of the scroll, for Android to prepare between frames. */
    override fun collectAdjacentPrefetchPositions(
        dx: Int,
        dy: Int,
        state: RecyclerView.State,
        registry: RecyclerView.LayoutManager.LayoutPrefetchRegistry,
    ) {
        if (dy == 0 || childCount == 0) return
        val from = scrolled - paddingTop
        val next = if (dy > 0) places.firstFrom(from + height) else places.firstBelow(from) - 1
        if (next < 0 || next >= places.count || next >= state.itemCount) return
        val away = if (dy > 0) places.tops[next] - from - height else from - places.tops[next] - places.heightOf(next)
        registry.addPosition(next, Math.max(0, away))
    }

    override fun scrollToPosition(position: Int) {
        if (position < 0 || position >= places.count) return
        scrolled = places.tops[position]
        requestLayout()
    }

    override fun computeVerticalScrollOffset(state: RecyclerView.State) = scrolled

    override fun computeVerticalScrollExtent(state: RecyclerView.State) = height

    override fun computeVerticalScrollRange(state: RecyclerView.State) = paddingTop + places.height + paddingBottom

    companion object {
        private val itemsOf by lazy { GifAdapter::class.java.getDeclaredField("items").apply { isAccessible = true } }

        /** Gives [list] this layout, with as many columns as Discord gave it. */
        fun use(list: RecyclerView) {
            val old = list.layoutManager as? StaggeredGridLayoutManager ?: return
            // Fails here, with Discord's layout still in place, rather than during a layout.
            itemsOf
            // Discord's space between the columns, which only works in its own layout.
            while (list.itemDecorationCount > 0) list.removeItemDecorationAt(0)
            list.layoutManager = GifGridLayout(Math.max(1, old.spanCount), ThemeUi.dp(list.context, 8))
        }
    }
}
