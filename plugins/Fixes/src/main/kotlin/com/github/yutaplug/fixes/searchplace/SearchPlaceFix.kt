package com.github.yutaplug.fixes.searchplace

import android.content.Context
import android.content.Intent
import android.os.Parcelable
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.app.AppFragment
import com.discord.stores.StoreSearchQuery
import com.discord.stores.StoreStream
import com.discord.utilities.search.network.state.QueryFetchState
import com.discord.utilities.search.network.state.SearchState
import com.discord.widgets.search.WidgetSearch
import com.github.yutaplug.fixes.Fix
import com.google.android.material.textfield.TextInputLayout
import rx.Observable
import rx.Subscription
import java.lang.ref.WeakReference
import b.a.d.j as Screens

/**
 * Jumping to a search result closes the search, and Discord forgets it. Here the text, the results and the place in
 * them are kept at that moment, and put back the next time the same server's or channel's search is opened. Going back
 * from a search starts the next one empty, as always.
 *
 * All of the hooks run once per search opened, or time Discord goes to its main screen.
 */
internal class SearchPlaceFix :
    Fix(
        "SearchScrollSaver",
        "Keep your place in search",
        "After you jump to a message from search, opening the search of that server or channel again shows the same " +
            "results, where you left off. Go back from the search to start a new one next time.",
    ) {
    /** A search that was left by a jump. The results are Discord's own, as many as were loaded. */
    private class Left(
        val user: Long,
        val type: Int,
        val target: Long,
        val text: String,
        val results: SearchState,
        val place: Parcelable?,
    )

    // Main thread only, all of these.
    private var left: Left? = null
    private var open: WeakReference<WidgetSearch>? = null

    /** The search being opened gets this back, once Discord has read its text. */
    private var returning: Left? = null

    /** What Discord last read from a search box, before the one being opened. */
    private var readBefore: Any? = null
    private var reading: Subscription? = null

    private val recreated by lazy { AppFragment::class.java.getDeclaredField("isRecreated").apply { isAccessible = true } }
    private val publish by lazy {
        StoreSearchQuery::class.java.getDeclaredMethod("updateAndPublish", SearchState::class.java)
            .apply { isAccessible = true }
    }

    override fun start(context: Context) {
        // Every jump goes through here while the search is still open, also from Search preview's page on top of it.
        patcher.patch(
            Screens::class.java.getDeclaredMethod("b", Context::class.java, java.lang.Boolean.TYPE, Intent::class.java),
            PreHook { call ->
                if (call.args[1] != true) return@PreHook
                try {
                    keep()
                } catch (e: Throwable) {
                    logger.error("Couldn't keep the search", e)
                }
            },
        )
        val bound = WidgetSearch::class.java.getDeclaredMethod("onViewBound", View::class.java)
        patcher.patch(
            bound,
            PreHook { call ->
                try {
                    prepare(call.thisObject as WidgetSearch, call.args[0] as View)
                } catch (e: Throwable) {
                    returning = null
                    logger.error("Couldn't put the search's text back", e)
                }
            },
        )
        patcher.patch(
            bound,
            Hook { call ->
                val search = WeakReference(call.thisObject as WidgetSearch)
                open = search
                returning?.let { putBack(search, it) }
                returning = null
            },
        )
    }

    override fun stop(context: Context) {
        reading?.unsubscribe()
        reading = null
        readBefore = null
        returning = null
        left = null
        open = null
    }

    private fun keep() {
        val search = open?.get() ?: return
        val view = search.view ?: return
        if (search.activity?.isFinishing != false) return
        left = null
        // Only there while the results show: typing something else clears them.
        val state = now(StoreStream.getSearch().storeSearchQuery.state) ?: return
        val hits = state.hits
        if (hits.isNullOrEmpty()) return
        if (state.queryFetchState != QueryFetchState.COMPLETED && state.queryFetchState != QueryFetchState.LOADING_MORE) return
        // More that was still being loaded won't come anymore, and has to be asked for again.
        val results = SearchState(
            QueryFetchState.COMPLETED,
            state.searchQuery,
            state.threads,
            state.threadMembers,
            hits,
            state.totalResults > hits.size,
            state.totalResults,
        )
        left = Left(
            StoreStream.getUsers().me.id,
            search.targetType,
            search.targetId,
            textBox(view)?.text?.toString() ?: return,
            results,
            listIn(view)?.layoutManager?.onSaveInstanceState(),
        )
    }

    /** Before Discord sets the search up. */
    private fun prepare(search: WidgetSearch, view: View) {
        returning = null
        val kept = left ?: return
        // Turned sideways, or opened again by Search after leaving the app: it has its own.
        if (recreated.getBoolean(search)) return
        val intent = search.mostRecentIntent
        if (intent.getIntExtra(WidgetSearch.INTENT_EXTRA_TARGET_TYPE, -1) != kept.type) return
        if (intent.getLongExtra(WidgetSearch.INTENT_EXTRA_TARGET_ID, 0L) != kept.target) return
        left = null
        if (StoreStream.getUsers().me.id != kept.user) return
        val box = textBox(view) ?: return
        val input = StoreStream.getSearch().storeSearchInput
        readBefore = now(input.currentParsedInput)
        input.updateInput(kept.text)
        box.setText(kept.text)
        box.setSelection(box.length())
        // Otherwise it opens the keyboard, like for a new search.
        recreated.setBoolean(search, true)
        returning = kept
    }

    /**
     * Discord reads the box's text on another thread, and drops the results each time it has. So they're put back right
     * after the first time, which is known by its answer not being the one from before.
     */
    private fun putBack(search: WeakReference<WidgetSearch>, kept: Left) {
        reading?.unsubscribe()
        val before = readBefore
        readBefore = null
        var found = false
        reading = StoreStream.getSearch().storeSearchInput.currentParsedInput.subscribe {
            if (!found && this !== before) {
                found = true
                Utils.mainThread.post {
                    reading?.unsubscribe()
                    reading = null
                    try {
                        show(search.get(), kept)
                    } catch (e: Throwable) {
                        logger.error("Couldn't put the search's results back", e)
                    }
                }
            }
        }
    }

    private fun show(search: WidgetSearch?, kept: Left) {
        val view = search?.view ?: return
        // Already typing something else, or closed.
        if (!started || search.activity?.isFinishing != false || textBox(view)?.text?.toString() != kept.text) return
        val list = listIn(view)
        val adapter = list?.adapter
        if (adapter != null && kept.place != null) {
            // The list forgets a place it's given while it's still empty.
            adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
                override fun onChanged() {
                    if (adapter.itemCount == 0) return
                    adapter.unregisterAdapterDataObserver(this)
                    list.layoutManager?.onRestoreInstanceState(kept.place)
                }
            })
        }
        publish.invoke(StoreStream.getSearch().storeSearchQuery, kept.results)
    }

    private fun textBox(view: View) =
        (view.findViewById<View>(Utils.getResId("widget_search_input", "id")) as? TextInputLayout)?.editText

    private fun listIn(view: View) = view.findViewById<View>(Utils.getResId("search_results_list", "id")) as? RecyclerView

    /** The value a stream of Discord's that remembers its last one has right now. */
    private fun <T> now(stream: Observable<T>): T? {
        var value: T? = null
        stream.subscribe { value = this }.unsubscribe()
        return value
    }
}
