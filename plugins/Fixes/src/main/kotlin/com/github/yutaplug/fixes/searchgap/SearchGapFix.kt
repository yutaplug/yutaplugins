package com.github.yutaplug.fixes.searchgap

import android.content.Context
import android.view.View
import com.aliucord.patcher.Hook
import com.discord.widgets.search.results.WidgetSearchResults
import com.discord.widgets.search.suggestions.WidgetSearchSuggestions
import com.github.yutaplug.fixes.Fix

/**
 * The search page keeps clear of the system bars as a whole, but the lists inside it are told to as well
 * (`fitsSystemWindows`), so they left the height of the status bar empty once more, under the search box. Their own
 * padding stays then, like the results' room at the end, which the bars' sizes replaced.
 *
 * Runs once per list made, right after Discord has set it and before the list gets the bars' sizes.
 */
internal class SearchGapFix :
    Fix(
        "SearchGap",
        "Gap above search results",
        "Removes the empty space between the search box and the results or suggestions when you search messages.",
    ) {
    override fun start(context: Context) {
        for (page in listOf(WidgetSearchResults::class.java, WidgetSearchSuggestions::class.java)) {
            patcher.patch(
                page.getDeclaredMethod("onViewBound", View::class.java),
                Hook { call -> (call.args[0] as View).fitsSystemWindows = false },
            )
        }
    }

    override fun stop(context: Context) {}
}
