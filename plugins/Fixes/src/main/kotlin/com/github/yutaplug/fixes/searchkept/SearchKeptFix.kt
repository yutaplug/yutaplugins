package com.github.yutaplug.fixes.searchkept

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.app.AppActivity
import com.discord.app.AppFragment
import com.discord.stores.StoreSearch
import com.discord.widgets.search.WidgetSearch
import com.discord.widgets.search.results.WidgetSearchResults
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.updater.UpdateNotifications
import com.google.android.material.textfield.TextInputLayout

/**
 * Discord's main screen is `singleTask`, so opening the app from its icon makes Android close every screen above it
 * (from the recent apps it doesn't). A search closed that way also clears its results. [SearchScreens] remembers the
 * search and what was opened from it, and opens them again; the results are never cleared in between.
 *
 * All of the hooks run once per screen opened or closed.
 */
internal class SearchKeptFix :
    Fix(
        "SearchKept",
        "Search after leaving the app",
        "Fixes your search, and an image or video you opened from it, being closed when you leave the app and open " +
            "it again from its icon.",
    ) {
    private var screens: SearchScreens? = null

    override fun start(context: Context) {
        val application = Utils.appContext.applicationContext as? Application ?: return
        val screens = SearchScreens(logger)
        this.screens = screens
        application.registerActivityLifecycleCallbacks(screens)

        // Before Discord and other hooks see the intent: the updater takes its own extra out of it.
        patcher.patch(
            AppActivity::class.java,
            "onNewIntent",
            arrayOf(Intent::class.java),
            PreHook { call ->
                if (fromIcon(call.args[0] as? Intent)) screens.openedFromIcon(call.thisObject as AppActivity)
            },
        )
        // When Discord has relaunched its main screen (a changed theme or language), the one Android looks for is
        // gone, and it opens a second one on top of the search instead of closing it.
        patcher.patch(
            AppActivity::class.java,
            "onCreate",
            arrayOf(Bundle::class.java),
            Hook { call ->
                val screen = call.thisObject as? AppActivity.Main ?: return@Hook
                if (call.args[0] == null && fromIcon(screen.intent) && screens.isUnder(screen)) screen.finish()
            },
        )
        patcher.patch(
            StoreSearch::class.java,
            "clear",
            emptyArray(),
            PreHook { call -> if (screens.keepResults()) call.result = null },
        )
        putBack(screens)
    }

    override fun stop(context: Context) {
        val screens = screens ?: return
        this.screens = null
        (Utils.appContext.applicationContext as? Application)?.unregisterActivityLifecycleCallbacks(screens)
        screens.forget()
    }

    /** The typed text and the place in the results, which belong to the closed screen's views. */
    private fun putBack(screens: SearchScreens) {
        val recreated = AppFragment::class.java.getDeclaredField("isRecreated").apply { isAccessible = true }
        patcher.patch(
            WidgetSearch::class.java.getDeclaredMethod("onViewBound", View::class.java),
            PreHook { call ->
                val text = screens.takeText() ?: return@PreHook
                // Otherwise it opens the keyboard, like for a new search.
                recreated.setBoolean(call.thisObject, true)
                val input = (call.args[0] as View).findViewById<View>(Utils.getResId("widget_search_input", "id"))
                // Discord isn't listening for typing yet, so this doesn't count as a new search.
                (input as? TextInputLayout)?.editText?.run {
                    setText(text)
                    setSelection(length())
                }
            },
        )
        patcher.patch(
            WidgetSearchResults::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val list = call.args[0] as? RecyclerView ?: return@Hook
                val adapter = list.adapter ?: return@Hook
                val place = screens.takePlace() ?: return@Hook
                // The list forgets a place it's given while it's still empty.
                adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
                    override fun onChanged() {
                        if (adapter.itemCount == 0) return
                        adapter.unregisterAdapterDataObserver(this)
                        list.layoutManager?.onRestoreInstanceState(place)
                    }
                })
            },
        )
    }

    private fun fromIcon(intent: Intent?): Boolean = intent != null &&
        intent.action == Intent.ACTION_MAIN &&
        intent.hasCategory(Intent.CATEGORY_LAUNCHER) &&
        !intent.hasExtra(UpdateNotifications.EXTRA)
}
