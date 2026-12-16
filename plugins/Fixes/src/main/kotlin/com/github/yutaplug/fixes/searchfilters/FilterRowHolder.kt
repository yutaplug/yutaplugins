package com.github.yutaplug.fixes.searchfilters

import android.app.DatePickerDialog
import android.content.Context
import android.content.res.Resources
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.utilities.mg_recycler.MGRecyclerDataPayload
import com.discord.utilities.mg_recycler.MGRecyclerViewHolder
import com.discord.utilities.mg_recycler.SingleTypePayload
import com.discord.utilities.search.query.node.QueryNode
import com.discord.utilities.search.query.node.content.ContentNode
import com.discord.widgets.search.suggestions.WidgetSearchSuggestionsAdapter
import java.util.Calendar
import java.util.Locale

/** A [FilterRow] in the suggestions: Discord's own row for a filter, or for an answer to `has:`. */
internal class FilterRowHolder(
    adapter: WidgetSearchSuggestionsAdapter,
    isFilter: Boolean,
    /** The plugin's own resources, for the icons 126.21 doesn't have. */
    private val resources: Resources?,
) : MGRecyclerViewHolder<WidgetSearchSuggestionsAdapter, MGRecyclerDataPayload>(
    Utils.getResId(
        if (isFilter) "widget_search_suggestions_item_suggestion" else "widget_search_suggestions_item_has",
        "layout",
    ),
    adapter,
) {
    private val icon: ImageView =
        itemView.findViewById(Utils.getResId(if (isFilter) "suggestion_example_icon" else "search_suggestions_item_has_icon", "id"))
    private val label: TextView =
        itemView.findViewById(Utils.getResId(if (isFilter) "suggestion_example_filter" else "search_suggestions_item_has_text", "id"))
    private val example: TextView? =
        if (isFilter) itemView.findViewById(Utils.getResId("suggestion_example_answer", "id")) else null

    override fun onConfigure(position: Int, item: MGRecyclerDataPayload) {
        super.onConfigure(position, item)
        val row = (item as SingleTypePayload<*>).data as FilterRow
        showIcon(row.icon)
        label.text = if (row.example != null) "${row.label}:" else row.label
        example?.text = row.example
        itemView.setOnClickListener { view ->
            if (row.datePrefix != null) pickDate(view.context, row) else search(row.next)
        }
    }

    /** The layouts tint their icon, so the plugin's own get the color of Discord's. */
    private fun showIcon(name: String) {
        val discords = if (name.startsWith("ic_search_")) 0 else Utils.getResId(name, "drawable")
        if (discords != 0) {
            icon.setImageDrawable(ContextCompat.getDrawable(icon.context, discords))
            return
        }
        val own = resources?.getIdentifier(name, "drawable", "com.github.yutaplug.fixes") ?: 0
        icon.setImageDrawable(if (own != 0) ResourcesCompat.getDrawable(resources!!, own, null) else null)
    }

    /** Android's date picker, which 126.21 uses itself for scheduled events. */
    private fun pickDate(context: Context, row: FilterRow) {
        val today = Calendar.getInstance()
        DatePickerDialog(
            context,
            { _, year, month, day ->
                val date = String.format(Locale.ROOT, "%04d-%02d-%02d", year, month + 1, day)
                search(row.next + ContentNode(row.datePrefix + date))
            },
            today.get(Calendar.YEAR),
            today.get(Calendar.MONTH),
            today.get(Calendar.DAY_OF_MONTH),
        ).show()
    }

    private fun search(query: List<QueryNode>) {
        StoreStream.getSearch().storeSearchInput.onQueryClicked(ArrayList(query))
    }
}
