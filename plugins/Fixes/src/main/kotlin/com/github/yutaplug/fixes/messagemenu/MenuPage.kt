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
) : SortedRowsPage(title, note, Place.values().map { Section(it.title, it.action) }) {
    override fun allRows() = layout.allRows()

    override fun sectionOf(key: String) = layout.placeOf(key).ordinal

    override fun labelOf(key: String, context: Context) = layout.labelOf(key, context)

    override fun iconOf(key: String, context: Context) = layout.iconOf(key, context)

    override fun save(rows: List<Pair<String, Int>>) {
        val places = Place.values()
        layout.save(rows.map { Pair(it.first, places[it.second]) })
    }

    override fun reset() = layout.reset()
}
