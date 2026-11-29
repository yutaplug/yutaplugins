package com.github.yutaplug.fixes.searchhistory

import android.content.Context
import com.aliucord.patcher.InsteadHook
import com.discord.stores.StoreSearch
import com.discord.utilities.persister.Persister
import com.discord.utilities.search.history.MGPreferenceSearchHistoryCache
import com.discord.utilities.search.history.MGPreferenceSearchHistoryCache.TargetHistory
import com.discord.utilities.search.query.node.QueryNode
import com.github.yutaplug.fixes.Fix
import java.util.LinkedList

/**
 * Discord keeps search history in a Persister but saves it with `persist = false`, so a change is only written
 * to disk whenever Discord next saves all its persisters. When the app is closed before that, clearing the
 * history is lost and it comes back. Discord also edits the history lists it already handed to the search
 * screen. Both changes are replaced here: new lists each time, saved right away.
 */
internal class ClearedSearchHistory :
    Fix(
        "SearchHistoryFix",
        "Search history",
        "Fixes cleared search history coming back after an app restart.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            MGPreferenceSearchHistoryCache::class.java.getDeclaredMethod("clear", StoreSearch.SearchTarget::class.java),
            InsteadHook { call ->
                val target = call.args[0] as StoreSearch.SearchTarget
                history(call.thisObject).getAndSet(true) { targets -> withoutTarget(targets, target) }
                null
            },
        )
        patcher.patch(
            MGPreferenceSearchHistoryCache::class.java.getDeclaredMethod(
                "persistQuery",
                StoreSearch.SearchTarget::class.java,
                List::class.java,
            ),
            InsteadHook { call ->
                val target = call.args[0] as StoreSearch.SearchTarget

                @Suppress("UNCHECKED_CAST")
                val query = ArrayList(call.args[1] as List<QueryNode>)
                history(call.thisObject).getAndSet(true) { targets -> withQuery(targets, target, query) }
                null
            },
        )
    }

    override fun stop(context: Context) {}

    @Suppress("UNCHECKED_CAST")
    private fun history(cache: Any): Persister<LinkedList<TargetHistory>> =
        MGPreferenceSearchHistoryCache.`access$getBackingCache$p`(cache as MGPreferenceSearchHistoryCache)
            as Persister<LinkedList<TargetHistory>>

    internal companion object {
        // Discord's own limits.
        private const val TARGETS = 10
        private const val QUERIES_PER_TARGET = 5

        /** The history without [target]'s pastQueries. */
        fun withoutTarget(targets: LinkedList<TargetHistory>, target: StoreSearch.SearchTarget): LinkedList<TargetHistory> {
            val result = LinkedList<TargetHistory>()
            for (entry in targets) if (entry.searchTarget != target) result.add(entry)
            return result
        }

        /**
         * The history with [query] as [target]'s newest query (moved up if it was searched before), and [target]
         * as the most recent place searched.
         */
        fun withQuery(
            targets: LinkedList<TargetHistory>,
            target: StoreSearch.SearchTarget,
            query: List<QueryNode>,
        ): LinkedList<TargetHistory> {
            val pastQueries = LinkedList<List<QueryNode>>()
            pastQueries.add(query)
            for (entry in targets) {
                if (entry.searchTarget != target) continue
                for (old in entry.recentQueries) {
                    if (pastQueries.size >= QUERIES_PER_TARGET) break
                    if (old != query) pastQueries.add(ArrayList(old))
                }
            }
            val result = LinkedList<TargetHistory>()
            result.add(TargetHistory(target, pastQueries))
            for (entry in targets) {
                if (result.size >= TARGETS) break
                if (entry.searchTarget != target) result.add(entry)
            }
            return result
        }
    }
}
