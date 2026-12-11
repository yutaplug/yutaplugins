package com.github.yutaplug.fixes.discovery

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.discord.views.SearchInputView
import com.discord.views.directories.ServerDiscoveryHeader
import com.github.yutaplug.fixes.SegmentedTabs
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton

/**
 * Discover, like newer Discord: Servers and Apps tabs, each with category chips.
 *
 * Servers opens on 126.21's own Discovery header ("Find your community on Discord", with its search box) over the
 * Featured servers, or a category's; tapping the header's box searches instead. A server's card previews it (Discord's
 * read-only view, with its own Join bar), or opens it when you're in it.
 *
 * Apps lists the app directory: Featured (the directory's search with nothing typed) or a category, with a search box;
 * an app's card opens its page ([AppPage]).
 *
 * Run by Aliucord's page proxy: never checks isAdded or view, and shows dialogs on the activity (see CLAUDE.md).
 */
internal class DiscoveryPage : SettingsPage() {
    private val logger = Logger("Fixes/ServerDiscovery")

    @Volatile private var open = false

    private var servers: ServersTab? = null
    private var apps: AppsTab? = null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        setActionBarTitle("Discover")
        val context = linearLayout.context
        val background = ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY)
        linearLayout.setBackgroundColor(background)
        linearLayout.setPadding(0, 0, 0, ThemeUi.dp(context, 8))

        val pinned = pinnedArea(background)
        val chipHolder = FrameLayout(context)
        val serversTab = ServersTab(context, chipHolder)
        val appsTab = AppsTab(context, chipHolder)
        servers = serversTab
        apps = appsTab
        val tabs = SegmentedTabs.make(context, listOf("Servers", "Apps"))
        tabs?.let {
            val side = ThemeUi.dp(context, 12)
            it.setOnSegmentSelectedChangeListener { index ->
                it.setSelectedIndex(index)
                showTab(index)
            }
            it.a(0)
            pinned.addView(
                it,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8)) },
            )
        }
        appsTab.searchBox?.let { pinned.addView(it) }
        pinned.addView(chipHolder)
        addView(serversTab.root)
        addView(appsTab.root)
        showTab(0)
    }

    override fun onDestroyView() {
        open = false
        servers?.stop()
        apps?.stop()
        super.onDestroyView()
    }

    private fun showTab(index: Int) {
        val showApps = index == 1
        servers?.setShown(!showApps)
        apps?.setShown(showApps)
    }

    /**
     * A place under the toolbar, in its app bar, that doesn't scroll: the tabs, the app search and the chips stay on
     * screen while the cards scroll. The top of the list when the page's layout isn't the expected one.
     */
    private fun pinnedArea(background: Int): LinearLayout {
        val area = LinearLayout(linearLayout.context).apply {
            orientation = LinearLayout.VERTICAL
            tag = PINNED_TAG
            setBackgroundColor(background)
        }
        val appBar = headerBar.parent as? AppBarLayout
        if (appBar == null) {
            addView(area)
            return area
        }
        appBar.findViewWithTag<View>(PINNED_TAG)?.let { appBar.removeView(it) }
        appBar.addView(area, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return area
    }

    /** A list that loads a page at a time, dropping answers meant for an older list. */
    private abstract inner class PagedList(protected val context: Context) {
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        protected val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        protected val status: TextView = DiscoveryViews.status(context)
        private val more: MaterialButton = DiscoveryViews.moreButton(context) { loadNext() }
        private var loading = false
        private var generation = 0

        /** Whether the tab has been shown (it loads then, not before). */
        protected var started = false

        protected abstract val what: String

        /** Loads the next page off the main thread: its views, and whether there's another. */
        protected abstract fun fetch(): Pair<List<() -> View>, Boolean>

        protected abstract fun reset()

        protected abstract fun emptyText(): String

        protected fun finishLayout() {
            root.addView(list)
            root.addView(status)
            root.addView(more)
        }

        fun restart() {
            if (!open) return
            generation++
            loading = false
            reset()
            list.removeAllViews()
            more.visibility = View.GONE
            loadNext()
        }

        private fun loadNext() {
            if (loading) return
            loading = true
            val asked = generation
            status.visibility = View.VISIBLE
            status.text = if (list.childCount == 0) "Loading $what…" else "Loading more $what…"
            more.visibility = View.GONE
            Utils.threadPool.execute {
                val page = try {
                    fetch()
                } catch (e: Throwable) {
                    logger.warn("Couldn't load $what: $e")
                    Utils.mainThread.post {
                        if (!open || asked != generation) return@post
                        loading = false
                        status.text = "Couldn't load $what: ${e.message}"
                        // To try again from where it stopped.
                        if (list.childCount > 0) more.visibility = View.VISIBLE
                    }
                    return@execute
                }
                Utils.mainThread.post {
                    if (!open || asked != generation) return@post
                    loading = false
                    for (make in page.first) {
                        try {
                            list.addView(make())
                        } catch (e: Throwable) {
                            logger.error("Couldn't show one of the $what", e)
                        }
                    }
                    if (list.childCount == 0) {
                        status.text = emptyText()
                    } else {
                        status.visibility = View.GONE
                    }
                    more.visibility = if (page.second) View.VISIBLE else View.GONE
                }
            }
        }
    }

    // region servers

    private inner class ServersTab(context: Context, private val chipHolder: FrameLayout) : PagedList(context) {
        override val what = "servers"

        private var categories: List<DiscoveryCategory> = emptyList()
        private var chips: DiscoveryViews.Chips? = null
        private var category: DiscoveryCategory? = null
        private var query = ""
        private var offset = 0

        private val header: ServerDiscoveryHeader? = try {
            ServerDiscoveryHeader(context, null).apply {
                setButtonOnClickListener { startSearch() }
            }
        } catch (e: Throwable) {
            logger.error("Couldn't add Discovery's header", e)
            null
        }
        private val searchBox: SearchInputView? = searchBox(context, "Explore servers") { typed ->
            query = typed
            Utils.mainThread.removeCallbacks(searchLater)
            if (typed.isEmpty()) {
                // Cleared: back to the header and the list.
                endSearch()
            } else {
                Utils.mainThread.postDelayed(searchLater, SEARCH_DELAY_MS)
            }
        }?.apply { visibility = View.GONE }
        private val title = DiscoveryViews.sectionTitle(context, FEATURED)
        private val searchLater = Runnable { restart() }

        init {
            header?.let { root.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
            searchBox?.let { root.addView(it) }
            root.addView(title)
            finishLayout()
            setChips(emptyList())
        }

        fun setShown(shown: Boolean) {
            root.visibility = if (shown) View.VISIBLE else View.GONE
            chips?.view?.visibility = if (shown) View.VISIBLE else View.GONE
            if (!shown || started) return
            started = true
            loadCategories()
            restart()
        }

        fun stop() {
            Utils.mainThread.removeCallbacks(searchLater)
        }

        private fun setChips(found: List<DiscoveryCategory>) {
            categories = found
            chips?.let { chipHolder.removeView(it.view) }
            val made = DiscoveryViews.chips(context, listOf(HOME) + found.map { it.name }) { index ->
                category = if (index == 0) null else categories[index - 1]
                restart()
            }
            made.view.visibility = if (root.visibility == View.VISIBLE) View.VISIBLE else View.GONE
            chipHolder.addView(made.view)
            chips = made
        }

        private fun loadCategories() {
            Utils.threadPool.execute {
                val found = try {
                    DiscoveryApi.categories()
                } catch (e: Throwable) {
                    logger.warn("Couldn't load the server categories: $e")
                    return@execute
                }
                // Before any chip was picked: a pick made in the meantime stays.
                Utils.mainThread.post { if (open && category == null) setChips(found) }
            }
        }

        private fun startSearch() {
            val box = searchBox ?: return
            header?.visibility = View.GONE
            title.visibility = View.GONE
            box.visibility = View.VISIBLE
            val field = box.editText as EditText
            field.requestFocus()
            field.post {
                (field.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showSoftInput(field, 0)
            }
        }

        private fun endSearch() {
            val box = searchBox ?: return
            box.visibility = View.GONE
            header?.visibility = View.VISIBLE
            title.visibility = View.VISIBLE
            (box.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(box.windowToken, 0)
            restart()
        }

        override fun reset() {
            offset = 0
            val name = category?.name
            // 126.21's own Discovery texts.
            header?.setTitle(if (name == null) text("guild_discovery_home_title", "Find your community on Discord") else categoryText("guild_discovery_category_title", name))
            header?.setDescription(text("guild_discovery_home_subtitle", "From gaming, to music, to learning, there's a place for you."))
            title.text = if (name == null) FEATURED else categoryText("guild_discovery_category_header", name)
        }

        override fun fetch(): Pair<List<() -> View>, Boolean> {
            val search = query
            val page = if (search.isEmpty()) DiscoveryApi.list(category?.id, offset) else DiscoveryApi.search(search, category?.id, offset)
            offset += page.servers.size
            return page.servers.map { server -> { DiscoveryViews.serverCard(context, server) { tapped(server.id) } } } to page.more
        }

        override fun emptyText() = if (query.isEmpty()) "No servers found here" else "No servers match \"$query\""

        private fun text(name: String, fallback: String): String = try {
            context.getString(Utils.getResId(name, "string"))
        } catch (_: Throwable) {
            fallback
        }

        private fun categoryText(name: String, category: String) = text(name, "{categoryName}").replace("{categoryName}", category)
    }

    private fun tapped(guildId: Long) {
        if (isMember(guildId)) openServer(guildId) else preview(guildId)
    }

    private fun isMember(guildId: Long): Boolean {
        val me = StoreStream.getUsers().me?.id ?: return false
        // A server you're only previewing is in Discord's list too, but you're not a member of it.
        return StoreStream.getGuilds().getMember(guildId, me) != null
    }

    /** Discord's read-only preview of the server, with its own bar to join it. */
    private fun preview(guildId: Long) {
        val activity = ChannelListParts.activityOf(linearLayout.context)
        try {
            StoreStream.getLurking().startLurkingAndNavigate(guildId, null, activity ?: Utils.appActivity)
        } catch (e: Throwable) {
            logger.error("Couldn't preview the server", e)
            Utils.showToast("Couldn't open the server")
            return
        }
        activity?.onBackPressed()
    }

    private fun openServer(guildId: Long) {
        StoreStream.getGuildSelected().set(guildId)
        ChannelListParts.activityOf(linearLayout.context)?.onBackPressed()
    }

    // endregion

    // region apps

    private inner class AppsTab(context: Context, private val chipHolder: FrameLayout) : PagedList(context) {
        override val what = "apps"

        private var categories: List<AppCategory> = emptyList()
        private var chips: DiscoveryViews.Chips? = null
        private var category: AppCategory? = null
        private var query = ""
        private var page = 1
        private val searchLater = Runnable { restart() }

        val searchBox: SearchInputView? = searchBox(context, "Search apps") { typed ->
            query = typed
            Utils.mainThread.removeCallbacks(searchLater)
            Utils.mainThread.postDelayed(searchLater, SEARCH_DELAY_MS)
        }

        init {
            root.setPadding(0, ThemeUi.dp(context, 4), 0, 0)
            finishLayout()
            setChips(emptyList())
        }

        fun setShown(shown: Boolean) {
            val visibility = if (shown) View.VISIBLE else View.GONE
            root.visibility = visibility
            searchBox?.visibility = visibility
            chips?.view?.visibility = visibility
            if (!shown || started) return
            started = true
            loadCategories()
            restart()
        }

        fun stop() {
            Utils.mainThread.removeCallbacks(searchLater)
        }

        private fun setChips(found: List<AppCategory>) {
            categories = found
            chips?.let { chipHolder.removeView(it.view) }
            val made = DiscoveryViews.chips(context, listOf(FEATURED_APPS) + found.map { it.name }) { index ->
                category = if (index == 0) null else categories[index - 1]
                restart()
            }
            made.view.visibility = if (root.visibility == View.VISIBLE) View.VISIBLE else View.GONE
            chipHolder.addView(made.view)
            chips = made
        }

        private fun loadCategories() {
            Utils.threadPool.execute {
                val found = try {
                    AppDirectory.categories()
                } catch (e: Throwable) {
                    logger.warn("Couldn't load the app categories: $e")
                    return@execute
                }
                Utils.mainThread.post { if (open && category == null) setChips(found) }
            }
        }

        override fun reset() {
            page = 1
        }

        override fun fetch(): Pair<List<() -> View>, Boolean> {
            val found = AppDirectory.search(query, category?.id, page)
            page++
            return found.apps.map { app -> { DiscoveryViews.appCard(context, app) { openApp(app) } } } to found.more
        }

        override fun emptyText() = if (query.isEmpty()) "No apps found here" else "No apps match \"$query\""
    }

    private fun openApp(app: ListedApp) {
        Utils.openPageWithProxy(linearLayout.context, AppPage(app))
    }

    // endregion

    /** Discord's own search box; [onChange] gets the trimmed text whenever it changes. */
    private fun searchBox(context: Context, hint: String, onChange: (String) -> Unit): SearchInputView? = try {
        val box = SearchInputView(context, null)
        box.setHint(hint)
        var last = ""
        (box.editText as EditText).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                val typed = text?.toString() ?: ""
                // Shows or hides the box's clear button.
                box.b(typed)
                val wanted = typed.trim()
                if (wanted == last) return
                last = wanted
                onChange(wanted)
            }
        })
        val side = ThemeUi.dp(context, 12)
        box.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8)) }
        box
    } catch (e: Throwable) {
        logger.error("Couldn't add a search box", e)
        null
    }

    private companion object {
        const val PINNED_TAG = "FixesDiscoverPinned"
        const val HOME = "Home"
        const val FEATURED = "Featured Servers"
        const val FEATURED_APPS = "Featured"
        const val SEARCH_DELAY_MS = 600L
    }
}
