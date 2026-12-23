package com.github.yutaplug.fixes.messagemenu

import android.content.Context
import com.github.yutaplug.fixes.SortedRowsPage

/** A menu's rows under three headers, one per [Place]. */
internal class MenuPage(
    title: String,
    /** What's explained above the first header. */
    note: String,
    override val resetTitle: String,
    override val resetText: String,
    private val layout: MenuLayout,
) : SortedRowsPage(title, if (layout.isOnCards) note + DIVIDERS else note, Place.values().map { Section(it.title, it.action) }) {
    override val dividerKey get() = if (layout.isOnCards) MenuOrder.DIVIDER else null

    override fun allRows() = layout.allRows()

    override fun sectionOf(key: String) = layout.placeOf(key).ordinal

    override fun labelOf(key: String, context: Context) = layout.labelOf(key, context)

    override fun iconOf(key: String, context: Context) = layout.iconOf(key, context)

    override fun save(rows: List<Pair<String, Int>>) {
        val places = Place.values()
        layout.save(rows.map { Pair(it.first, places[it.second]) })
    }

    override fun reset() = layout.reset()

    private companion object {
        const val DIVIDERS = "\n\nThe options between two dividers are on one card. Drag a divider to move it, tap it to remove it, or tap an " +
            "option to add one above it."
    }
}
