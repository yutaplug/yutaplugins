package com.github.yutaplug.fixes.searchfilters

import android.content.Context
import android.text.SpannableStringBuilder
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.domain.ModelSearchResponse
import com.discord.simpleast.core.parser.Parser
import com.discord.stores.StoreSearch
import com.discord.stores.StoreSearchQuery
import com.discord.stores.StoreStream
import com.discord.utilities.mg_recycler.MGRecyclerDataPayload
import com.discord.utilities.search.network.SearchQuery
import com.discord.utilities.search.network.state.SearchState
import com.discord.utilities.search.query.FilterType
import com.discord.utilities.search.query.node.QueryNode
import com.discord.utilities.search.query.node.answer.AnswerNode
import com.discord.utilities.search.query.node.answer.HasAnswerOption
import com.discord.utilities.search.query.node.answer.UserNode
import com.discord.utilities.search.query.node.content.ContentNode
import com.discord.utilities.search.query.node.filter.FilterNode
import com.discord.utilities.search.query.parsing.QueryParser
import com.discord.utilities.search.strings.SearchStringProvider
import com.discord.utilities.search.validation.SearchData
import com.discord.widgets.search.WidgetSearch
import com.discord.widgets.search.suggestions.WidgetSearchSuggestions
import com.discord.widgets.search.suggestions.WidgetSearchSuggestionsAdapter
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import rx.Observable
import java.util.Locale
import java.util.regex.Pattern

/**
 * Newer Discord's message search filters. 126.21 knows from, mentions, has and in; these add the rest of what the
 * search API takes ([ExtraFilter], [ExtraHas]).
 *
 * Every hook here runs once per search, per change of the typed text, or per row made: none is on a busy path.
 */
internal class SearchFiltersFix :
    Fix(
        "Scout",
        "Search filters",
        "Newer Discord's filters for searching messages: before, during and after a date, pinned, authorType, " +
            "fileType, fileName, linkFrom, and has: poll or forward. Also exclude: link, file, bot and more, and sort: " +
            "newest, oldest or relevant.",
    ) {
    /** Also used by the settings page while the fix is off. */
    val order by lazy { FilterOrder(settings) }

    override val fixActions
        get() = listOf(
            FixAction("Sort the filters", "Drag the search filters into the order you want.", isPage = true) {
                Utils.openPageWithProxy(it, FilterOrderPage(order))
            },
        )

    // Made again with each search screen, for the language it's in.
    @Volatile private var filters = ExtraFilters { null }

    @Volatile private var suggestions = FilterSuggestions(filters, { null }) { null }

    override fun start(context: Context) {
        patcher.patch(
            WidgetSearch::class.java.getDeclaredMethod("onViewBound", View::class.java),
            PreHook { call -> readWords((call.args[0] as View).context) },
        )
        wholeHasAnswers()
        plainUsernames()
        addSuggestions()
        sendFilters()
    }

    override fun stop(context: Context) {}

    /** Discord's own words for the filters, all read now so that nothing keeps the screen. */
    private fun readWords(context: Context) {
        val words = HashMap<String, String>()
        for (name in WORDS) {
            val id = Utils.getResId("search_$name", "string")
            if (id != 0) words["search_$name"] = context.getString(id)
        }
        val read = ExtraFilters { words[it] }
        filters = read
        suggestions = FilterSuggestions(read, { order.saved }) { words[it] }
    }

    /**
     * Discord takes an answer to has: (link, file, image, ...) out of the beginning of any word, so "linkFrom:" was
     * read as "link" and "From:", and searching for "linked" or "files" looked for "link ed" and "file s". Whole
     * words only now.
     */
    private fun wholeHasAnswers() {
        val rule = Class.forName("com.discord.utilities.search.query.parsing.QueryParser\$Companion\$getHasAnswerRule\$1")
        val makeRule = rule
            .getDeclaredConstructor(SearchStringProvider::class.java, Pattern::class.java, Pattern::class.java)
            .apply { isAccessible = true }
        val rules = Parser::class.java.getDeclaredField("rules").apply { isAccessible = true }
        patcher.patch(
            QueryParser::class.java.getDeclaredConstructor(SearchStringProvider::class.java),
            Hook { call ->
                @Suppress("UNCHECKED_CAST")
                val list = rules.get(call.thisObject) as MutableList<Any>
                val at = list.indexOfFirst { rule.isInstance(it) }
                if (at < 0) return@Hook
                val words = call.args[0] as SearchStringProvider
                val any = HasAnswerOption.values().map { it.getLocalizedInputText(words) }
                    .sortedByDescending { it.length }.joinToString("|") { Pattern.quote(it) }
                val pattern = Pattern.compile("^\\s*($any)(?=\\s|$)", Pattern.UNICODE_CASE)
                list[at] = makeRule.newInstance(words, pattern, pattern)
            },
        )
    }

    /** See [PlainUsernames]. The untyped methods are hooked, since those are the ones Rx calls. */
    private fun plainUsernames() {
        val any = Any::class.java
        patcher.patch(
            Class.forName("com.discord.stores.StoreSearchInput\$init\$1").getDeclaredMethod("call", any),
            Hook { call ->
                @Suppress("UNCHECKED_CAST")
                val query = call.result as? List<QueryNode> ?: return@Hook
                call.result = PlainUsernames.keepSpace(call.args[0] as? String ?: return@Hook, query)
            },
        )
        // The text so far, on its way to the suggestions.
        patcher.patch(
            Class.forName("com.discord.widgets.search.suggestions.WidgetSearchSuggestions\$Model\$Companion\$get\$1")
                .getDeclaredMethod("call", any, any, any),
            PreHook { call -> resolveNames(call.args, 1, 0, true) },
        )
        // The search that's sent, before it's added to the recent ones.
        patcher.patch(
            Class.forName("com.discord.stores.StoreSearchQuery\$parseAndQuery\$2").getDeclaredMethod("call", any, any),
            PreHook { call -> resolveNames(call.args, 0, 1, false) },
        )
        // Once per answer in a suggestion that was tapped or a recent search.
        patcher.patch(
            AnswerNode::class.java.getDeclaredMethod("render", SpannableStringBuilder::class.java, any),
            PreHook { call ->
                val name = (call.thisObject as? UserNode)?.let { PlainUsernames.shown(it) } ?: return@PreHook
                (call.args[0] as SpannableStringBuilder).append(name).append(' ')
                call.result = null
            },
        )
    }

    private fun resolveNames(args: Array<Any?>, query: Int, data: Int, typing: Boolean) {
        @Suppress("UNCHECKED_CAST")
        val nodes = args[query] as? List<QueryNode> ?: return
        args[query] = PlainUsernames.resolve(nodes, args[data] as? SearchData ?: return, typing)
    }

    private fun addSuggestions() {
        patcher.patch(
            WidgetSearchSuggestions.Model::class.java.getDeclaredConstructor(List::class.java, List::class.java),
            Hook { call ->
                try {
                    val model = call.thisObject as WidgetSearchSuggestions.Model

                    @Suppress("UNCHECKED_CAST")
                    suggestions.addTo(model.suggestionItems as MutableList<MGRecyclerDataPayload>, model.query)
                } catch (e: Throwable) {
                    logger.error("Couldn't suggest the new search filters", e)
                }
            },
        )
        patcher.patch(
            WidgetSearchSuggestionsAdapter::class.java
                .getDeclaredMethod("onCreateViewHolder", ViewGroup::class.java, Int::class.javaPrimitiveType),
            PreHook { call ->
                val type = call.args[1] as Int
                if (type == FilterSuggestions.MORE_ROW) {
                    val adapter = call.thisObject as WidgetSearchSuggestionsAdapter
                    call.result = MoreFiltersHolder(adapter) { suggestions.moreOpen = it }
                    return@PreHook
                }
                if (type != FilterSuggestions.FILTER_ROW && type != FilterSuggestions.ANSWER_ROW) return@PreHook
                val adapter = call.thisObject as WidgetSearchSuggestionsAdapter
                call.result = FilterRowHolder(adapter, type == FilterSuggestions.FILTER_ROW, resources)
            },
        )
    }

    private fun sendFilters() {
        // Takes the new filters out of the text and adds what they ask for, before Discord turns the rest into a query.
        patcher.patch(
            SearchQuery.Builder::class.java.getDeclaredMethod("buildFrom", List::class.java, SearchData::class.java),
            PreHook { call ->
                @Suppress("UNCHECKED_CAST")
                val query = call.args[0] as List<QueryNode>
                call.args[0] = takeFilters(query, call.thisObject as SearchQuery.Builder)
            },
        )

        val request = Class.forName("com.discord.utilities.search.network.SearchFetcher\$getRestObservable\$3")
        val target = request.getDeclaredField("\$searchTarget").apply { isAccessible = true }
        val last = request.getDeclaredField("\$oldestMessageId").apply { isAccessible = true }
        val sent = request.getDeclaredField("\$searchQuery").apply { isAccessible = true }
        val state = StoreSearchQuery::class.java.getDeclaredField("currentSearchState").apply { isAccessible = true }
        patcher.patch(
            // The typed method, which the bridge Rx calls goes through.
            request.getDeclaredMethod("call", Int::class.javaObjectType),
            PreHook { call ->
                val query = sent.get(call.thisObject) as SearchQuery
                if (!FilterSearch.needed(query)) return@PreHook
                val where = target.get(call.thisObject) as StoreSearch.SearchTarget
                val lastId = last.get(call.thisObject) as Long?
                val attempts = call.args[0] as Int?
                val hits = (state.get(StoreStream.getSearch().storeSearchQuery) as SearchState?)?.hits
                val shown = if (lastId == null || hits == null) 0 else hits.size
                // Subscribed to on Discord's network thread, like the request it stands in for.
                call.result = Observable.D<ModelSearchResponse> { FilterSearch.fetch(where, query, lastId, shown, attempts) }
            },
        )
    }

    private fun takeFilters(query: List<QueryNode>, builder: SearchQuery.Builder): List<QueryNode> {
        val params = ExtraParams()
        val result = ArrayList<QueryNode>()
        val text = StringBuilder()
        var current: FilterType? = null
        for (node in query) {
            if (node is FilterNode || (node is AnswerNode && node.validFilters.contains(current) && !filters.awaitsValue(text.toString()))) {
                takeFromText(text, result, params)
                result.add(node)
                if (node is FilterNode) current = node.filterType
            } else {
                text.append(node.text).append(' ')
            }
        }
        takeFromText(text, result, params)
        for ((name, values) in params.values) {
            for (value in values) builder.appendParam(name, value)
        }
        params.order?.let { builder.appendParam(FilterSearch.ORDER, it.name) }
        return result
    }

    /** Moves [text] to [result] without the new filters, which go to [params]. */
    private fun takeFromText(text: StringBuilder, result: ArrayList<QueryNode>, params: ExtraParams) {
        var typed = text.toString().trim()
        text.setLength(0)
        val before = result.lastOrNull()
        if (before is FilterNode) {
            val word = typed.substringBefore(" ")
            val taken = when (before.filterType) {
                FilterType.HAS -> {
                    val has = ExtraHas.values().firstOrNull { it.word == word.lowercase(Locale.ROOT) }
                    has != null && params.add("has", has.apiValue)
                }
                // Discord only takes name#1234 here, and searched for an id as text: that finds messages mentioning it.
                FilterType.FROM -> ExtraFilters.userId(word)?.let { params.add("author_id", it) } ?: false
                FilterType.MENTIONS -> ExtraFilters.userId(word)?.let { params.add("mentions", it) } ?: false
                else -> false
            }
            if (taken) typed = typed.substring(word.length)
        }
        val rest = filters.extract(typed, params)
        if (rest.isNotEmpty()) result.add(ContentNode(rest))
    }

    private companion object {
        /** The names of Discord's strings for filters, what can follow them, and dates, without their `search_`. */
        val WORDS = listOf(
            "filter_from", "filter_mentions", "filter_has", "filter_in", "filter_before", "filter_during", "filter_after",
            "filter_file_type", "filter_file_name", "filter_link_from", "answer_from", "answer_mentions", "answer_has",
            "answer_in", "answer_date", "answer_file_type", "answer_file_name", "answer_link_from", "shortcut_today",
            "answer_has_link", "answer_has_embed", "answer_has_attachment", "answer_has_video", "answer_has_image",
            "answer_has_sound", "answer_has_sticker", "shortcut_yesterday", "shortcut_week", "shortcut_month", "shortcut_year", "pick_date",
        )
    }
}
