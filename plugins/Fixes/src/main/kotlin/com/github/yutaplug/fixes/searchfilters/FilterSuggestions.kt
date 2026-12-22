package com.github.yutaplug.fixes.searchfilters

import com.discord.utilities.mg_recycler.MGRecyclerDataPayload
import com.discord.utilities.mg_recycler.SingleTypePayload
import com.discord.utilities.search.query.FilterType
import com.discord.utilities.search.query.node.QueryNode
import com.discord.utilities.search.query.node.answer.AnswerNode
import com.discord.utilities.search.query.node.content.ContentNode
import com.discord.utilities.search.query.node.filter.FilterNode
import com.discord.utilities.search.suggestion.SearchSuggestionEngine
import com.discord.utilities.search.suggestion.entries.FilterSuggestion
import com.discord.utilities.search.suggestion.entries.SearchSuggestion
import java.util.Locale

/**
 * A suggestion under the search box. Tapping it makes [next] the search's text; with [datePrefix] it asks for a date
 * first and adds it behind that. A data class, since Discord's list compares its rows to see what changed.
 */
internal data class FilterRow(
    val label: String,
    /** What can follow a filter, shown behind its name; null for an answer. */
    val example: String?,
    val icon: String,
    val next: List<QueryNode>,
    val datePrefix: String? = null,
    /** The filter this row is for, as [FilterOrder] knows it; null for an answer. */
    val filter: String? = null,
)

/** The rows the new filters add to the search screen's suggestions, for what's typed so far. */
internal class FilterSuggestions(
    private val filters: ExtraFilters,
    private val order: () -> FilterOrder.Saved?,
    private val translate: (String) -> String?,
) {
    /** Whether More filters is open: kept while the search changes, and closed again in the next search. */
    @Volatile var moreOpen = false

    /** Adds the rows for [query] to [items], the suggestions Discord made for it. */
    fun addTo(items: MutableList<MGRecyclerDataPayload>, query: List<QueryNode>) {
        // The text at the end that isn't part of one of Discord's filters, and what's in front of it.
        val kept = ArrayList<QueryNode>()
        val typed = ArrayList<QueryNode>()
        var current: FilterType? = null
        for (node in query) {
            if (node is FilterNode || (node is AnswerNode && node.validFilters.contains(current) && !filters.awaitsValue(textOf(typed)))) {
                kept.addAll(typed)
                typed.clear()
                kept.add(node)
                if (node is FilterNode) current = node.filterType
            } else {
                typed.add(node)
            }
        }
        val waiting = (kept.lastOrNull() as? FilterNode)?.filterType
        val text = textOf(typed)

        val open = filters.openIn(text)
        if (open != null) {
            addAnswers(items, kept, text.substring(0, open.start), open)
            // Behind "exclude: link" Discord offers its own filters already: "link" isn't text to it.
            if (filters.isValid(open.filter, open.value)) addFilters(items, kept, text, "", query.last() is ContentNode)
            return
        }
        if (waiting != null && typed.size <= 1) {
            if (waiting == FilterType.HAS) addHasAnswers(items, kept, text)
            return
        }
        val partial = (typed.lastOrNull() as? ContentNode)?.text?.toString()?.trim() ?: ""
        addFilters(items, kept, text.substring(0, text.length - partial.length).trim(), partial, false)
    }

    private fun textOf(nodes: List<QueryNode>) = nodes.joinToString(" ") { it.text.toString().trim() }

    /** What can follow the filter being typed. */
    private fun addAnswers(
        items: MutableList<MGRecyclerDataPayload>,
        kept: List<QueryNode>,
        before: String,
        open: ExtraFilters.Open,
    ) {
        val name = before + filters.nameOf(open.filter) + ": "
        val wanted = open.value.lowercase(Locale.ROOT)
        val answers = filters.answersOf(open.filter)
        val rows = ArrayList<FilterRow>()
        if (answers.none { it.lowercase(Locale.ROOT) == wanted }) {
            for (answer in answers) {
                if (!answer.lowercase(Locale.ROOT).contains(wanted)) continue
                val next = kept + ContentNode(name + ExtraFilters.quoted(answer))
                val icon = if (open.filter == ExtraFilter.EXCLUDE) filters.excludedBy(answer)?.icon else null
                rows.add(FilterRow(answer, null, icon ?: iconOf(open.filter), next))
            }
        }
        if (open.filter.isDate && wanted.isEmpty()) {
            rows.add(FilterRow(translate("search_pick_date") ?: "Pick a date", null, iconOf(open.filter), kept, name))
        }
        val category = if (open.filter.isDate) SearchSuggestion.Category.BEFORE_DATE else SearchSuggestion.Category.FILTER
        insert(items, rows, category, NO_TYPE)
    }

    /** The new answers behind Discord's own ones for `has:`, or the filters once one is typed. */
    private fun addHasAnswers(items: MutableList<MGRecyclerDataPayload>, kept: List<QueryNode>, text: String) {
        val wanted = text.lowercase(Locale.ROOT)
        val rows = ArrayList<FilterRow>()
        for (answer in ExtraHas.values()) {
            if (answer.word == wanted) {
                addFilters(items, kept, text, "", true)
                return
            }
            if (!answer.word.contains(wanted)) continue
            val icon = if (answer == ExtraHas.POLL) "ic_search_poll" else "ic_search_forward"
            rows.add(FilterRow(answer.word, null, icon, kept + ContentNode(answer.word)))
        }
        insert(items, rows, SearchSuggestion.Category.HAS, HAS_TYPE)
    }

    /**
     * The filters whose name has [partial] in it, to go behind [before]. With [all], Discord's own too: it doesn't
     * offer them behind text, which is what a finished new filter is to it.
     */
    private fun addFilters(
        items: MutableList<MGRecyclerDataPayload>,
        kept: List<QueryNode>,
        before: String,
        partial: String,
        all: Boolean,
    ) {
        val start = if (before.isEmpty()) kept else kept + ContentNode(before)
        val wanted = partial.lowercase(Locale.ROOT)
        val rows = ArrayList<FilterRow>()
        for (own in OWN) {
            if (own.type == FilterType.IN && SearchSuggestionEngine.INSTANCE.targetGuildId == null) continue
            val name = translate("search_filter_${own.name}") ?: own.name
            // Discord looks for "has" under the name of "mentions" by mistake, so typing it never offered the filter.
            val missed = own.type == FilterType.HAS && wanted.isNotEmpty() && "$name:".contains(wanted) &&
                !"${translate("search_filter_mentions") ?: "mentions"}:".contains(partial)
            if (!all && !missed) continue
            val example = translate("search_answer_${own.name}") ?: ""
            rows.add(FilterRow(name, example, own.icon, start + FilterNode(own.type, name), filter = own.name))
        }
        for (filter in ExtraFilter.values()) {
            val name = filters.nameOf(filter)
            if (!"$name:".lowercase(Locale.ROOT).contains(wanted)) continue
            val example = filter.exampleResource?.let(translate) ?: filter.example
            rows.add(FilterRow(name, example, iconOf(filter), start + ContentNode("$name:"), filter = filter.key))
        }
        insert(items, rows, SearchSuggestion.Category.FILTER, FILTER_TYPE)
        order()?.let { arrange(items, it, wanted.isEmpty()) }
    }

    /**
     * Puts the filters in the user's order, Discord's and the new ones together. With [collapse], those the user put
     * behind More filters go there; otherwise part of a name was typed, and every filter that has it is shown.
     */
    private fun arrange(items: MutableList<MGRecyclerDataPayload>, order: FilterOrder.Saved, collapse: Boolean) {
        val first = items.indexOfFirst { filterOf(it) != null }
        if (first < 0) return
        val shown = ArrayList<MGRecyclerDataPayload>()
        val more = ArrayList<MGRecyclerDataPayload>()
        for (item in items) {
            val filter = filterOf(item) ?: continue
            (if (collapse && filter in order.more) more else shown).add(item)
        }
        val byRank = compareBy<MGRecyclerDataPayload> { order.rankOf(filterOf(it)!!) }
        shown.sortWith(byRank)
        more.sortWith(byRank)
        items.removeAll { filterOf(it) != null }
        if (more.isNotEmpty()) {
            val open = moreOpen
            shown.add(moreRow(MoreFilters(open, more.joinToString(", ") { nameOf(filterOf(it)!!) }, more)))
            if (open) shown.addAll(more)
        }
        items.addAll(first, shown)
    }

    /** The filter a suggestion is for, as [FilterOrder] knows it, or null when it isn't one. */
    private fun filterOf(item: MGRecyclerDataPayload): String? {
        if (item.type != FILTER_TYPE && item.type != FILTER_ROW) return null
        val data = (item as? SingleTypePayload<*>)?.data
        if (data is FilterRow) return data.filter
        val type = (data as? FilterSuggestion)?.filterType ?: return null
        return OWN.firstOrNull { it.type == type }?.name
    }

    private fun nameOf(filter: String): String {
        val extra = ExtraFilter.values().firstOrNull { it.key == filter }
        return if (extra != null) filters.nameOf(extra) else translate("search_filter_$filter") ?: filter
    }

    /** Puts [rows] behind Discord's last row of [type], or under a header of their own at the top. */
    private fun insert(
        items: MutableList<MGRecyclerDataPayload>,
        rows: List<FilterRow>,
        category: SearchSuggestion.Category,
        type: Int,
    ) {
        if (rows.isEmpty()) return
        val added = ArrayList<MGRecyclerDataPayload>()
        for (row in rows) {
            val view = if (row.example != null) FILTER_ROW else ANSWER_ROW
            added.add(SingleTypePayload(row, "fixes-${category.name}-${row.label}", view))
        }
        var at = items.size - 1
        while (at >= 0 && items[at].type != type) at--
        if (at < 0) added.add(0, SingleTypePayload(category, category.name, HEADER_TYPE))
        items.addAll(at + 1, added)
    }

    private class Own(val type: FilterType, val name: String, val icon: String)

    companion object {
        /** View types of the new rows, away from Discord's own (0 to 6). */
        const val FILTER_ROW = 7401
        const val ANSWER_ROW = 7402
        const val MORE_ROW = 7403

        // Discord's view types for a header, a filter and an answer to has:.
        private const val HEADER_TYPE = 0
        private const val FILTER_TYPE = 2
        private const val HAS_TYPE = 5
        private const val NO_TYPE = -1

        private val OWN = listOf(
            Own(FilterType.FROM, "from", "ic_members_24dp"),
            Own(FilterType.MENTIONS, "mentions", "ic_mentions_white_24dp"),
            Own(FilterType.HAS, "has", "ic_attachment_white_24dp"),
            Own(FilterType.IN, "in", "ic_text_channel_white_24dp"),
        )

        fun moreRow(more: MoreFilters) = SingleTypePayload(more, "fixes-more-filters", MORE_ROW)

        /** The icon of a filter, by the name [FilterOrder] knows it by. */
        fun iconOf(filter: String): String =
            OWN.firstOrNull { it.name == filter }?.icon ?: iconOf(ExtraFilter.values().first { it.key == filter })

        private fun iconOf(filter: ExtraFilter) = when (filter) {
            ExtraFilter.BEFORE, ExtraFilter.DURING, ExtraFilter.AFTER -> "ic_calendar_white_24dp"
            ExtraFilter.PINNED -> "ic_pin_24dp"
            ExtraFilter.AUTHOR_TYPE -> "ic_profile_24dp"
            ExtraFilter.FILE_TYPE, ExtraFilter.FILE_NAME -> "ic_attachment_white_24dp"
            ExtraFilter.LINK_FROM -> "ic_diag_link_24dp"
            // Red by itself; the row gives it the color of the others.
            ExtraFilter.EXCLUDE -> "ic_remove_circle_outline_red_24dp"
            ExtraFilter.SORT -> "ic_sort_white_24dp"
        }
    }
}
