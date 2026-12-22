package com.github.yutaplug.fixes.searchfilters

import android.content.Context
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.github.yutaplug.fixes.SortedRowsPage

/** The search filters in the order they're suggested in, and those behind More filters. */
internal class FilterOrderPage(private val order: FilterOrder) :
    SortedRowsPage(
        "Search filters",
        "Drag a filter to move it, or tap it to pick where it goes. Typing part of a filter's name while searching " +
            "always finds it, also when it's under More filters.",
        listOf(Section("Shown", "Always show"), Section("Under More filters", "Put under More filters")),
    ) {
    override val resetTitle get() = "Reset the search filters?"
    override val resetText get() = "They go back to their usual order, with none under More filters."

    override fun allRows() = order.saved?.order ?: FilterOrder.ALL

    override fun sectionOf(key: String) = if (order.saved?.more?.contains(key) == true) 1 else 0

    override fun labelOf(key: String, context: Context): String {
        val extra = ExtraFilter.values().firstOrNull { it.key == key }
        val name = if (extra != null) extra.resource else "search_filter_$key"
        val id = if (name == null) 0 else Utils.getResId(name, "string")
        return if (id == 0) key else context.getString(id)
    }

    override fun iconOf(key: String, context: Context) =
        ContextCompat.getDrawable(context, Utils.getResId(FilterSuggestions.iconOf(key), "drawable"))?.mutate()

    override fun save(rows: List<Pair<String, Int>>) = order.save(rows.map { Pair(it.first, it.second == 1) })

    override fun reset() = order.reset()
}
