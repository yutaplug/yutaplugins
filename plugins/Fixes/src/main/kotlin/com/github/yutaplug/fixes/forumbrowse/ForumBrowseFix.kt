package com.github.yutaplug.fixes.forumbrowse

import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.wrappers.ChannelWrapper
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreStream
import com.discord.widgets.forums.ForumBrowserItem
import com.discord.widgets.forums.WidgetForumBrowser
import com.discord.widgets.forums.WidgetForumBrowserViewModel
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap

/**
 * Newer Discord's forum tools, above a forum's posts: a search box, Sort (recent activity or creation time) and
 * Tags (posts with any or all of the picked tags).
 *
 * Sorting alone reorders the posts the forum already loaded. A title or tags switch the list to Discord's thread
 * search ([ThreadSearch]), which also finds archived posts, a page at a time as the list is scrolled. Either way the
 * list goes through the view model's own `setupListViewState`, and its posts are made by Discord's own item maker,
 * so they look and open like Discord's: while it builds, the list handed to its `ViewState.Loaded` is swapped.
 */
internal class ForumBrowseFix :
    Fix(
        "ForumSearch",
        "Forum search and filters",
        "Search a forum's posts, sort them by recent activity or creation time, and show only posts with the tags " +
            "you pick, from a bar above the posts.",
    ) {
    private val filters = object : LinkedHashMap<Long, ForumFilter>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ForumFilter>?) = size > MAX_FORUMS
    }

    /** Each open forum list's view model and the arguments of its last build, to build it again. */
    private val lastBuild = WeakHashMap<WidgetForumBrowserViewModel, Array<Any?>>()
    private var buildingModel: WidgetForumBrowserViewModel? = null
    private var buildingState: WidgetForumBrowserViewModel.StoreState.Loaded? = null

    private val bars = Collections.newSetFromMap(WeakHashMap<FilterBar, Boolean>())
    private val handler = Handler(Looper.getMainLooper())
    private var typing: Runnable? = null

    private val setupList: Method by lazy {
        WidgetForumBrowserViewModel::class.java.declaredMethods.first { it.name == "setupListViewState" }
            .apply { isAccessible = true }
    }
    private val itemMaker by lazy { Class.forName(WidgetForumBrowserViewModel::class.java.name + "\$setupListViewState\$1") }
    private val makeItem: Method by lazy { itemMaker.getDeclaredMethod("invoke", Channel::class.java) }

    override fun start(context: Context) {
        sheetHost = this
        patcher.patch(
            setupList,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val model = param.thisObject as WidgetForumBrowserViewModel
                    buildingModel = model
                    buildingState = param.args[0] as WidgetForumBrowserViewModel.StoreState.Loaded
                    lastBuild[model] = arrayOf(param.args[0], param.args[1])
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    buildingModel = null
                    buildingState = null
                }
            },
        )
        patcher.patch(
            WidgetForumBrowserViewModel.ViewState.Loaded::class.java.declaredConstructors.first { it.parameterTypes.size == 7 },
            PreHook { call ->
                val model = buildingModel ?: return@PreHook
                val state = buildingState ?: return@PreHook
                val filter = filters[call.args[5] as Long] ?: return@PreHook
                try {
                    call.args[1] = listFor(filter, call.args[1] as List<*>, model, state)
                } catch (e: Throwable) {
                    logger.error("Couldn't filter the forum's posts", e)
                }
            },
        )
        // Scrolling near the end loads older posts; while searching, the search's next page instead.
        patcher.patch(
            WidgetForumBrowserViewModel::class.java.getDeclaredMethod("maybeFetchOlderPosts", Long::class.java, Long::class.java),
            PreHook { call ->
                val forumId = call.args[0] as Long
                val filter = filters[forumId] ?: return@PreHook
                if (!filter.searching) return@PreHook
                if (filter.hasMore && !filter.loading) loadPage(forumId, filter)
                call.result = null
            },
        )
        patcher.patch(
            WidgetForumBrowser::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    addBar(call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the forum bar", e)
                }
            },
        )
        patcher.patch(
            WidgetForumBrowser::class.java.getDeclaredMethod("configureListState", WidgetForumBrowserViewModel.ViewState.Loaded::class.java),
            Hook { call ->
                val state = call.args[0] as WidgetForumBrowserViewModel.ViewState.Loaded
                val root = (call.thisObject as WidgetForumBrowser).view ?: return@Hook
                barIn(root)?.bind(state.channelId)
                val filter = filters[state.channelId] ?: return@Hook
                if (filter.toTop) {
                    filter.toTop = false
                    root.findViewById<RecyclerView>(Utils.getResId("recycler_view", "id"))?.let { list -> list.post { list.scrollToPosition(0) } }
                }
            },
        )
    }

    override fun stop(context: Context) {
        sheetHost = null
        handler.removeCallbacksAndMessages(null)
        typing = null
        val forums = filters.keys.toList()
        filters.clear()
        for (bar in ArrayList(bars)) (bar.parent as? ViewGroup)?.removeView(bar)
        bars.clear()
        // Back to Discord's own list.
        for (forumId in forums) rebuild(forumId)
        lastBuild.clear()
    }

    fun filterOf(forumId: Long): ForumFilter? = filters[forumId]

    private fun filter(forumId: Long): ForumFilter = filters[forumId] ?: ForumFilter().also { filters[forumId] = it }

    /** The forum's tags, empty when it has none. */
    fun tagsOf(forumId: Long) = StoreStream.getChannels().getChannel(forumId)?.let { ChannelWrapper(it).availableTags }.orEmpty()

    fun typed(forumId: Long, text: String) {
        val filter = filter(forumId)
        if (filter.query.trim() == text.trim()) {
            filter.query = text
            return
        }
        filter.query = text
        typing?.let { handler.removeCallbacks(it) }
        val run = Runnable { changed(forumId) }
        typing = run
        // Clearing the box shows the forum at once; typing waits for a pause.
        if (text.trim().isEmpty()) run.run() else handler.postDelayed(run, TYPING_PAUSE_MS)
    }

    fun setSort(forumId: Long, byCreation: Boolean) {
        val filter = filter(forumId)
        if (filter.byCreation == byCreation) return
        filter.byCreation = byCreation
        changed(forumId)
    }

    fun setTags(forumId: Long, tags: Collection<Long>, matchAll: Boolean) {
        val filter = filter(forumId)
        filter.tags.clear()
        filter.tags.addAll(tags)
        filter.matchAll = matchAll
        changed(forumId)
    }

    fun openTags(view: View, forumId: Long) {
        val activity = activityOf(view.context) ?: Utils.appActivity ?: return
        ForumTagFilterSheet.open(activity.supportFragmentManager, forumId)
    }

    private fun changed(forumId: Long) {
        val filter = filter(forumId)
        filter.toTop = true
        filter.generation++
        filter.found.clear()
        filter.hasMore = false
        filter.loading = false
        for (bar in bars) bar.refresh()
        if (filter.searching) loadPage(forumId, filter) else rebuild(forumId)
    }

    private fun loadPage(forumId: Long, filter: ForumFilter) {
        filter.loading = true
        val generation = filter.generation
        val wanted = filter.snapshot()
        val offset = filter.found.size
        rebuild(forumId)
        Utils.threadPool.execute {
            val answer: Any = try {
                ThreadSearch.fetch(forumId, wanted, offset)
            } catch (e: Throwable) {
                e
            }
            handler.post {
                // Replaced by another search, or the fix stopped.
                if (filters[forumId] !== filter || filter.generation != generation) return@post
                filter.loading = false
                if (answer is ThreadSearch.Page) {
                    val known = HashSet<Long>()
                    for (post in filter.found) known.add(post.k())
                    for (post in answer.posts) if (known.add(post.k())) filter.found.add(post)
                    filter.hasMore = answer.hasMore && answer.posts.isNotEmpty()
                    fetchFirstMessages(forumId, answer.posts)
                } else {
                    filter.hasMore = false
                    val error = answer as Throwable
                    logger.warn("Forum search failed: $error")
                    Utils.showToast("Couldn't search the forum: ${error.message ?: error}")
                }
                rebuild(forumId)
            }
        }
    }

    /** The posts' first messages, which their cards show, fetched as Discord does for the posts it lists. */
    private fun fetchFirstMessages(forumId: Long, posts: List<Channel>) {
        if (posts.isEmpty()) return
        for ((model, args) in ArrayList(lastBuild.entries)) {
            val forum = (args[0] as WidgetForumBrowserViewModel.StoreState.Loaded).channel
            if (forum.k() != forumId) continue
            try {
                for (post in posts) model.enqueueForumPostFirstMessageFetch(forumId, forum.i(), post.k())
                model.maybeFetchForumPostFirstMessages(forumId, forum.i(), false)
            } catch (e: Throwable) {
                logger.warn("Couldn't fetch the posts' first messages: $e")
            }
            return
        }
    }

    /** Builds the forum's list again, through Discord's own code (and so through the swap above). */
    private fun rebuild(forumId: Long) {
        for ((model, args) in ArrayList(lastBuild.entries)) {
            if ((args[0] as WidgetForumBrowserViewModel.StoreState.Loaded).channel.k() != forumId) continue
            try {
                setupList.invoke(model, *args)
            } catch (e: Throwable) {
                logger.error("Couldn't show the forum's posts", e)
            }
        }
    }

    private fun listFor(
        filter: ForumFilter,
        discords: List<*>,
        model: WidgetForumBrowserViewModel,
        state: WidgetForumBrowserViewModel.StoreState.Loaded,
    ): List<*> {
        if (!filter.searching) return if (filter.byCreation) newestFirst(discords) else discords
        // Discord's item maker, with its own set of posts already made.
        val maker = itemMaker.declaredConstructors[0].newInstance(model, LinkedHashSet<Long>(), state)
        val shown = ArrayList<Any>(filter.found.size + 1)
        for (post in filter.found) makeItem.invoke(maker, post)?.let { shown.add(it) }
        // It queued the posters' member requests; Discord sends its own queue before this point.
        try {
            WidgetForumBrowserViewModel.`access$getGuildMemberRequester$p`(model).performQueuedRequests()
        } catch (_: Throwable) {
        }
        if (filter.loading) {
            shown.add(ForumBrowserItem.LoadingItem.INSTANCE)
        } else if (shown.isEmpty()) {
            shown.add(ForumBrowserItem.HeaderItem(Utils.getResId("no_results_found", "string")))
        }
        return shown
    }

    /** Each run of posts (pinned, active, archived) newest first, pinned posts still on top. */
    private fun newestFirst(items: List<*>): List<Any?> {
        val out = ArrayList<Any?>(items.size)
        val run = ArrayList<ForumBrowserItem.PostItem>()
        for (item in items) {
            if (item is ForumBrowserItem.PostItem) {
                run.add(item)
                continue
            }
            Collections.sort(run, NEWEST_FIRST)
            out.addAll(run)
            run.clear()
            out.add(item)
        }
        Collections.sort(run, NEWEST_FIRST)
        out.addAll(run)
        return out
    }

    private fun addBar(root: View) {
        val appBar = root.findViewById<ViewGroup>(Utils.getResId("thread_browser_toolbar", "id")) ?: return
        if (barIn(root) != null) return
        val bar = FilterBar(appBar.context, this)
        appBar.addView(bar, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bars.add(bar)
    }

    private fun barIn(root: View): FilterBar? {
        val appBar = root.findViewById<ViewGroup>(Utils.getResId("thread_browser_toolbar", "id")) ?: return null
        var i = 0
        while (i < appBar.childCount) {
            val child = appBar.getChildAt(i++)
            if (child is FilterBar) return child
        }
        return null
    }

    private fun activityOf(context: Context): FragmentActivity? {
        var current: Context? = context
        while (current != null) {
            if (current is FragmentActivity) return current
            current = (current as? ContextWrapper)?.baseContext
        }
        return null
    }

    companion object {
        private const val MAX_FORUMS = 20
        private const val TYPING_PAUSE_MS = 400L

        /** The running fix, for the tag sheet (which Android may recreate on its own). */
        @Volatile internal var sheetHost: ForumBrowseFix? = null

        private val NEWEST_FIRST = Comparator<ForumBrowserItem.PostItem> { a, b ->
            val first = a.post.channel
            val second = b.post.channel
            val pinnedA = ChannelUtils.A(first)
            if (pinnedA != ChannelUtils.A(second)) {
                if (pinnedA) -1 else 1
            } else {
                java.lang.Long.compare(second.k(), first.k())
            }
        }
    }
}
