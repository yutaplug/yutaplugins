package com.github.yutaplug.fixes.searchfilters

import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.utilities.mg_recycler.MGRecyclerDataPayload
import com.discord.utilities.mg_recycler.MGRecyclerViewHolder
import com.discord.utilities.mg_recycler.SingleTypePayload
import com.discord.widgets.search.suggestions.WidgetSearchSuggestionsAdapter

/** The row that shows and hides the [filters] behind it, which come right after it while it's [open]. */
internal data class MoreFilters(val open: Boolean, val names: String, val filters: List<MGRecyclerDataPayload>)

/** [MoreFilters] in the suggestions, as Discord's own row for a filter. [onToggled] is told whether it's open now. */
internal class MoreFiltersHolder(
    private val list: WidgetSearchSuggestionsAdapter,
    private val onToggled: (Boolean) -> Unit,
) : MGRecyclerViewHolder<WidgetSearchSuggestionsAdapter, MGRecyclerDataPayload>(
    Utils.getResId("widget_search_suggestions_item_suggestion", "layout"),
    list,
) {
    private val arrow: ImageView = itemView.findViewById(Utils.getResId("suggestion_example_icon", "id"))
    private val names: TextView = itemView.findViewById(Utils.getResId("suggestion_example_answer", "id"))

    init {
        arrow.setImageDrawable(ContextCompat.getDrawable(arrow.context, Utils.getResId("ic_arrow_down_24dp", "drawable")))
        itemView.findViewById<TextView>(Utils.getResId("suggestion_example_filter", "id")).text = "More filters"
        itemView.setOnClickListener { toggle() }
    }

    override fun onConfigure(position: Int, item: MGRecyclerDataPayload) {
        super.onConfigure(position, item)
        val more = (item as SingleTypePayload<*>).data as MoreFilters
        arrow.rotation = if (more.open) 180f else 0f
        names.text = if (more.open) "" else more.names
    }

    private fun toggle() {
        val items = ArrayList<MGRecyclerDataPayload>(list.internalData)
        val at = items.indexOfFirst { it.type == FilterSuggestions.MORE_ROW }
        if (at < 0) return
        val more = (items[at] as SingleTypePayload<*>).data as MoreFilters
        items[at] = FilterSuggestions.moreRow(more.copy(open = !more.open))
        if (more.open) items.removeAll(HashSet(more.filters)) else items.addAll(at + 1, more.filters)
        onToggled(!more.open)
        list.setData(items)
    }
}
