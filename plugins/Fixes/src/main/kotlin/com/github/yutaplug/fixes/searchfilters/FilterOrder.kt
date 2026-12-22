package com.github.yutaplug.fixes.searchfilters

import com.aliucord.Logger
import com.aliucord.api.SettingsAPI
import com.github.yutaplug.fixes.messagemenu.MenuOrder
import org.json.JSONArray
import org.json.JSONObject

/** The user's order of the search filters, and which are behind More filters. Filters are known by their English names. */
internal class FilterOrder(private val settings: SettingsAPI) {
    /** Never changed, only replaced: suggestions are made off the main thread. */
    class Saved(val order: List<String>, val more: Set<String>) {
        private val rank = HashMap<String, Int>().apply { for (key in order) put(key, size) }

        fun rankOf(key: String): Int = rank[key] ?: order.size
    }

    /** What the user picked, or null for the usual order with nothing behind More filters. */
    @Volatile var saved: Saved? = read()
        private set

    private fun read(): Saved? {
        val text = settings.getString(KEY, "")
        if (text.isEmpty()) return null
        return try {
            val json = JSONObject(text)
            of(keys(json, "order"), keys(json, "more"))
        } catch (e: Throwable) {
            Logger("Fixes").error("Couldn't read the order of the search filters", e)
            null
        }
    }

    private fun keys(from: JSONObject, name: String): List<String> {
        val list = from.optJSONArray(name) ?: return emptyList()
        val found = ArrayList<String>(list.length())
        var i = 0
        while (i < list.length()) found.add(list.getString(i++))
        return found
    }

    /** All filters in order, each with whether it's behind More filters. */
    fun save(filters: List<Pair<String, Boolean>>) {
        val order = JSONArray()
        val more = JSONArray()
        for ((key, behindMore) in filters) {
            order.put(key)
            if (behindMore) more.put(key)
        }
        settings.setString(KEY, JSONObject().put("order", order).put("more", more).toString())
        saved = of(filters.map { it.first }, filters.filter { it.second }.map { it.first })
    }

    fun reset() {
        settings.remove(KEY)
        saved = null
    }

    companion object {
        private const val KEY = "searchFiltersOrder"

        /** Discord's own filters, then the new ones. */
        val ALL: List<String> = listOf("from", "mentions", "has", "in") + ExtraFilter.values().map { it.key }

        /** Also has the filters added to Fixes since [order] was saved, each behind the one it's usually behind. */
        fun of(order: List<String>, more: Collection<String>) = Saved(MenuOrder.merge(order.filter { it in ALL }, ALL), HashSet(more))
    }
}
