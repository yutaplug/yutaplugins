package com.github.yutaplug.fixes.pluginbrowser

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ClickableSpan
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SelectDialog
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.ChangelogUtils
import com.aliucord.utils.DimenUtils
import com.aliucord.utils.MDUtils
import com.aliucord.views.Button
import com.aliucord.views.TextInput
import com.aliucord.widgets.PluginCard
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.Fixes
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.lytefast.flexinput.R

/**
 * Every plugin in Aliucord's plugin repository ([RepoCatalog]), drawn with Aliucord's own plugin cards. A search box
 * and filters (status, developer, sort, and hiding plugins Fixes already replaces) narrow the list, which is shown a
 * page at a time; each card installs, updates or uninstalls its plugin in place ([RepoInstaller]).
 */
internal class PluginBrowserPage(private val fixes: Fixes) : SettingsPage() {
    /** What the Show filter keeps. */
    private enum class Status(val key: String, val label: String) {
        ALL("all", "All plugins"),
        NOT_INSTALLED("notInstalled", "Not installed"),
        INSTALLED("installed", "Installed"),
        UPDATES("updates", "Updates available"),
    }

    private enum class Order(val key: String, val label: String) {
        NAME("name", "Name"),
        DEVELOPER("developer", "Developer"),
        REPOSITORY("repository", "Repository"),
    }

    /** False once the page is closed: Aliucord's proxy never adds the page, so `isAdded` can't tell. */
    @Volatile private var open = false

    private val logger = Logger("Fixes/PluginBrowser")

    private var catalog: List<RepoPlugin> = emptyList()
    private var query = ""

    /** The developer filter (a lowercase shown name), or null for everyone. Not saved: it's for one look. */
    private var developer: String? = null

    /** Plugins being downloaded, by name. */
    private val busy = HashSet<String>()

    /** The filtered list, and how much of it is drawn. */
    private var matches: List<RepoPlugin> = emptyList()
    private var drawn = 0

    private lateinit var status: TextView
    private lateinit var cards: LinearLayout
    private lateinit var more: Button

    private val searchDelay = Runnable { if (open) applyFilters() }

    private var statusFilter: Status
        get() = Status.values().firstOrNull { it.key == fixes.settings.getString(STATUS_KEY, "") } ?: Status.ALL
        set(value) = fixes.settings.setString(STATUS_KEY, value.key)

    private var order: Order
        get() = Order.values().firstOrNull { it.key == fixes.settings.getString(ORDER_KEY, "") } ?: Order.NAME
        set(value) = fixes.settings.setString(ORDER_KEY, value.key)

    private var hideFixesPlugins: Boolean
        get() = fixes.settings.getBool(HIDE_REPLACED_KEY, true)
        set(value) = fixes.settings.setBool(HIDE_REPLACED_KEY, value)

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        setActionBarTitle("Browse Plugins")
        setActionBarSubtitle(SUBTITLE)
        val ctx = linearLayout.context
        val background = ThemeUi.color(ctx, "colorBackgroundPrimary", Color.DKGRAY)
        linearLayout.setBackgroundColor(background)

        val refresh = Utils.getResId("ic_refresh_white_a60_24dp", "drawable")
        if (refresh != 0) {
            addHeaderButton("Refresh", ContextCompat.getDrawable(ctx, refresh)) {
                load(true)
                true
            }
        }
        addFilterButton()

        val search = TextInput(ctx)
        val searchHint = Utils.getResId("search", "string")
        search.setHint(if (searchHint != 0) ctx.getString(searchHint) else "Search")
        search.editText.setText(query)
        search.editText.maxLines = 1
        search.editText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                query = text?.toString()?.trim()?.lowercase() ?: ""
                // Filtered once typing pauses, not on every letter.
                Utils.mainThread.removeCallbacks(searchDelay)
                Utils.mainThread.postDelayed(searchDelay, 250)
            }
        })
        pinSearch(search, background)

        status = TextView(ctx, null, 0, R.i.UiKit_Settings_Item_SubText)
        addView(status)
        cards = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        addView(cards)
        more = Button(ctx)
        more.setOnClickListener { drawMore() }
        addView(more)

        load(false)
    }

    override fun onDestroyView() {
        open = false
        Utils.mainThread.removeCallbacks(searchDelay)
        filterItem = null
        super.onDestroyView()
    }

    /**
     * The search box goes under the toolbar, in the page's app bar, which doesn't scroll (its toolbar has no scroll
     * flags), so it stays on screen while the plugins scroll under it. In the list if the layout isn't the expected one.
     */
    private fun pinSearch(search: View, background: Int) {
        val ctx = linearLayout.context
        val area = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            tag = PINNED_TAG
            setBackgroundColor(background)
            // Lined up with the cards below, which sit inside the page's own padding.
            val vertical = ThemeUi.dp(ctx, 8)
            setPadding(linearLayout.paddingLeft, vertical, linearLayout.paddingRight, vertical)
        }
        val appBar = headerBar.parent as? com.google.android.material.appbar.AppBarLayout
        if (appBar == null) {
            addView(search)
            return
        }
        area.addView(search)
        // The same view can be bound again: drop the last copy.
        appBar.findViewWithTag<View>(PINNED_TAG)?.let { appBar.removeView(it) }
        appBar.addView(area, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // region filter button

    private var filterItem: android.view.MenuItem? = null

    /** Discord's filter icon at the right of the header, opening the filters ([PluginFiltersSheet]). */
    private fun addFilterButton() {
        val menu = headerBar.menu
        menu.findItem(FILTER_ITEM)?.let { menu.removeItem(FILTER_ITEM) }
        val item = menu.add(android.view.Menu.NONE, FILTER_ITEM, android.view.Menu.NONE, "Filters")
        item.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        item.setOnMenuItemClickListener {
            dialogs()?.let { PluginFiltersSheet(this).show(it, "FixesPluginFilters") }
            true
        }
        filterItem = item
        showFilterState()
    }

    /** Whether the filters hide some plugins: Show or Developer narrowed. Sort only orders, and hiding replaced plugins is the default. */
    private fun filtersActive() = statusFilter != Status.ALL || developer != null

    /** The filter icon, with a red dot while [filtersActive]. */
    private fun showFilterState() {
        val item = filterItem ?: return
        val ctx = linearLayout.context
        val icon = Utils.getResId("ic_filter_list_white_24dp", "drawable")
        if (icon == 0) return
        val tint = ThemeUi.color(ctx, "colorInteractiveNormal", Color.LTGRAY)
        val drawable = com.discord.utilities.drawable.DrawableCompat.getDrawable(ctx, icon, tint) ?: return
        if (!filtersActive()) {
            item.icon = drawable
            return
        }
        val size = ThemeUi.dp(ctx, 8)
        val dot = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(ContextCompat.getColor(ctx, Utils.getResId("status_red", "color")))
            setSize(size, size)
        }
        val full = ThemeUi.dp(ctx, 24)
        item.icon = android.graphics.drawable.LayerDrawable(arrayOf(drawable, dot)).apply {
            // The dot in the icon's top right corner.
            setLayerInset(1, full - size, 0, 0, full - size)
        }
    }

    // endregion

    // region loading

    private fun load(again: Boolean) {
        val known = RepoCatalog.loaded
        if (known != null && !again) {
            catalog = known
            applyFilters()
            return
        }
        cards.removeAllViews()
        more.visibility = View.GONE
        setActionBarSubtitle(SUBTITLE)
        showStatus("Loading plugins…")
        Utils.threadPool.execute {
            val fetched = try {
                RepoCatalog.fetch()
            } catch (e: Throwable) {
                logger.error("Couldn't load the plugin repository", e)
                null
            }
            Utils.mainThread.post {
                if (!open) return@post
                if (fetched == null) {
                    showStatus("Couldn't load the plugin list. Check your connection and tap Refresh.")
                    return@post
                }
                catalog = fetched
                applyFilters()
            }
        }
    }

    // endregion

    // region filters

    // What the filters sheet shows and changes. Each change filters the list again and updates the filter icon.

    fun statusLabel() = statusFilter.label

    fun orderLabel() = order.label

    fun developerLabel(): String {
        val key = developer ?: return "Everyone"
        return catalog.asSequence().flatMap { it.developers.asSequence() }
            .firstOrNull { it.shownName.lowercase() == key }?.shownName ?: key
    }

    var hidesReplacedPlugins: Boolean
        get() = hideFixesPlugins
        set(value) {
            hideFixesPlugins = value
            filtersChanged()
        }

    /** Back to every plugin: Show all, everyone's. Sort and hiding replaced plugins are kept. */
    fun resetFilters() {
        statusFilter = Status.ALL
        developer = null
        filtersChanged()
    }

    fun hasActiveFilters() = filtersActive()

    private fun filtersChanged() {
        if (!open) return
        showFilterState()
        applyFilters()
    }

    private fun select(title: String, labels: List<String>, picked: (Int) -> Unit) {
        // The page runs through Aliucord's proxy, which has no fragment manager of its own: dialogs go on the activity.
        val manager = dialogs() ?: return
        SelectDialog().apply {
            this.title = title
            items = labels.toTypedArray()
            onResultListener = { which -> if (open) picked(which) }
        }.show(manager, "FixesPluginBrowserFilter")
    }

    fun pickStatus(then: () -> Unit) {
        val all = Status.values()
        select("Show", all.map { it.label }) { which ->
            statusFilter = all[which]
            filtersChanged()
            then()
        }
    }

    fun pickOrder(then: () -> Unit) {
        val all = Order.values()
        select("Sort by", all.map { it.label }) { which ->
            order = all[which]
            filtersChanged()
            then()
        }
    }

    /** Everyone, then each developer by name, with how many plugins they have listed. */
    fun pickDeveloper(then: () -> Unit) {
        if (catalog.isEmpty()) return
        val counts = HashMap<String, Int>()
        val names = HashMap<String, String>()
        for (plugin in catalog) {
            for (each in plugin.developers) {
                val key = each.shownName.lowercase()
                counts[key] = (counts[key] ?: 0) + 1
                if (!names.containsKey(key)) names[key] = each.shownName
            }
        }
        val keys = counts.keys.sortedWith(String.CASE_INSENSITIVE_ORDER)
        val labels = ArrayList<String>(keys.size + 1)
        labels.add("Everyone")
        for (key in keys) labels.add("${names[key]} (${counts[key]})")
        select("Developer", labels) { which ->
            setDeveloper(if (which == 0) null else keys[which - 1])
            then()
        }
    }

    private fun setDeveloper(key: String?) {
        developer = key
        filtersChanged()
    }

    /** The fix that already does what [plugin] does, when Fixes replaces it. */
    private fun replacingFix(plugin: RepoPlugin): Fix? {
        val name = plugin.name.lowercase()
        return fixes.fixes.firstOrNull { fix -> fix.replacedPlugins.any { it.lowercase() == name } }
    }

    private fun applyFilters() {
        if (!open || !::cards.isInitialized) return
        val wanted = statusFilter
        val kept = catalog.filter { plugin ->
            if (query.isNotEmpty() && !plugin.searchText.contains(query)) return@filter false
            val who = developer
            if (who != null && plugin.developers.none { it.shownName.lowercase() == who }) return@filter false
            if (hideFixesPlugins) {
                val fix = replacingFix(plugin)
                if (fix != null && fixes.isFixEnabled(fix)) return@filter false
            }
            when (wanted) {
                Status.ALL -> true
                Status.INSTALLED -> RepoInstaller.isInstalled(plugin.name)
                Status.NOT_INSTALLED -> !RepoInstaller.isInstalled(plugin.name)
                Status.UPDATES -> hasUpdate(plugin)
            }
        }
        matches = when (order) {
            Order.NAME -> kept.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            Order.DEVELOPER -> kept.sortedWith(
                compareBy<RepoPlugin, String>(String.CASE_INSENSITIVE_ORDER) { it.developers.firstOrNull()?.shownName ?: "" }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
            )
            Order.REPOSITORY -> kept.sortedWith(
                compareBy<RepoPlugin, String>(String.CASE_INSENSITIVE_ORDER) { it.repository }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
            )
        }
        redraw(PAGE)
    }

    private fun hasUpdate(plugin: RepoPlugin): Boolean {
        val installed = RepoInstaller.installedVersion(plugin.name) ?: return false
        return RepoInstaller.isNewer(plugin.version, installed)
    }

    // endregion

    // region cards

    /** Draws the first [count] matches again. */
    private fun redraw(count: Int) {
        cards.removeAllViews()
        drawn = 0
        // The count is in the subtitle; the line under the search only says when there's nothing to show.
        setActionBarSubtitle(SUBTITLE + " • " + if (matches.size == 1) "1 plugin" else "${matches.size} plugins")
        showStatus(
            when {
                catalog.isEmpty() -> "No plugins listed"
                matches.isEmpty() -> if (filtersActive()) "No plugins match. Check the filters at the top right." else "No plugins match"
                else -> null
            },
        )
        val target = Math.min(Math.max(count, PAGE), matches.size)
        while (drawn < target) cards.addView(card(matches[drawn++]))
        updateMore()
    }

    /** The line above the cards, for loading, errors and no matches; hidden otherwise. */
    private fun showStatus(text: String?) {
        status.text = text ?: ""
        status.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    private fun drawMore() {
        val target = Math.min(drawn + PAGE, matches.size)
        while (drawn < target) cards.addView(card(matches[drawn++]))
        updateMore()
    }

    private fun updateMore() {
        val left = matches.size - drawn
        more.visibility = if (left > 0) View.VISIBLE else View.GONE
        more.text = "Show more ($left left)"
    }

    /** One plugin, on Aliucord's plugin card (the one its Plugins page uses), without the on/off switch. */
    private fun card(plugin: RepoPlugin): View {
        val ctx = cards.context
        val card = PluginCard(ctx)
        card.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = DimenUtils.defaultPadding }
        card.switchHeader.setButtonVisibility(false)
        card.titleView.text = title(plugin)

        val fix = replacingFix(plugin)
        val description = SpannableStringBuilder()
        if (plugin.description.isNotEmpty()) {
            description.append(
                try {
                    MDUtils.render(plugin.description)
                } catch (_: Throwable) {
                    plugin.description
                },
            )
        }
        if (fix != null) {
            if (description.isNotEmpty()) description.append("\n\n")
            description.append("Fixes' \"${fix.title}\" fix already does this")
            description.append(if (fixes.isFixEnabled(fix)) "." else " (it's off).")
        }
        card.descriptionView.text = description
        card.descriptionView.visibility = if (description.isEmpty()) View.GONE else View.VISIBLE

        val installed = RepoInstaller.isInstalled(plugin.name)
        val update = hasUpdate(plugin)
        // Fixes isn't updated from here: reloading it would unload this very page.
        val isSelf = plugin.name == fixes.name
        val action = card.settingsButton
        when {
            isSelf || RepoInstaller.isBuiltIn(plugin.name) -> action.visibility = View.GONE
            plugin.name in busy -> {
                action.visibility = View.VISIBLE
                action.text = "Installing…"
                action.isEnabled = false
            }
            !installed || update -> {
                action.visibility = View.VISIBLE
                action.text = if (installed) "Update" else "Install"
                action.isEnabled = true
                action.setOnClickListener { askInstall(plugin, fix) }
            }
            else -> action.visibility = View.GONE
        }
        card.uninstallButton.visibility = if (installed && !isSelf && plugin.name !in busy) View.VISIBLE else View.GONE
        card.uninstallButton.setOnClickListener { askUninstall(plugin) }

        card.repoButton.visibility = if (plugin.sourceUrl.isNotEmpty()) View.VISIBLE else View.GONE
        card.repoButton.setOnClickListener { Utils.launchUrl(plugin.sourceUrl) }
        card.changeLogButton.visibility = if (plugin.changelog.isNotEmpty()) View.VISIBLE else View.GONE
        card.changeLogButton.setOnClickListener { showChangelog(it.context, plugin) }
        return card
    }

    /** "Name v1.0.0 by A, B", with each developer tappable to show only their plugins. */
    private fun title(plugin: RepoPlugin): CharSequence {
        val text = SpannableStringBuilder(plugin.name)
        if (plugin.version.isNotEmpty()) text.append(" v").append(plugin.version)
        val installed = RepoInstaller.installedVersion(plugin.name)
        if (installed != null && installed != plugin.version) text.append(" (installed v").append(installed).append(")")
        var first = true
        for (each in plugin.developers) {
            text.append(if (first) " by " else ", ")
            first = false
            val start = text.length
            text.append(each.shownName)
            val key = each.shownName.lowercase()
            text.setSpan(
                object : ClickableSpan() {
                    override fun onClick(widget: View) {
                        if (open) setDeveloper(key)
                    }
                },
                start,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        return text
    }

    private fun showChangelog(ctx: Context, plugin: RepoPlugin) {
        val github = Utils.getResId("ic_account_github_white_24dp", "drawable")
        val footer = if (github != 0 && plugin.sourceUrl.isNotEmpty()) {
            arrayOf(ChangelogUtils.FooterAction(github, plugin.sourceUrl))
        } else {
            emptyArray()
        }
        ChangelogUtils.show(ctx, "${plugin.name} v${plugin.version}", null, plugin.changelog, *footer)
    }

    // endregion

    // region actions

    private fun dialogs() = ChannelListParts.activityOf(linearLayout.context)?.supportFragmentManager

    /** Installs at once, unless a fix that's on already does the same: then it asks first. */
    private fun askInstall(plugin: RepoPlugin, fix: Fix?) {
        if (fix == null || !fixes.isFixEnabled(fix)) {
            install(plugin)
            return
        }
        val manager = dialogs() ?: return
        val dialog = ConfirmDialog()
        dialog.setTitle("Install ${plugin.name}?")
            .setDescription(
                "Fixes' \"${fix.title}\" fix already does this. Fixes will offer to turn one of them off the next time " +
                    "Discord starts.",
            )
            .setOnOkListener {
                dialog.dismiss()
                install(plugin)
            }
        dialog.show(manager, "FixesPluginBrowserInstall")
    }

    private fun install(plugin: RepoPlugin) {
        if (!busy.add(plugin.name)) return
        redraw(drawn)
        RepoInstaller.install(plugin) {
            busy.remove(plugin.name)
            if (open) redraw(drawn)
        }
    }

    private fun askUninstall(plugin: RepoPlugin) {
        val manager = dialogs() ?: return
        val dialog = ConfirmDialog()
        dialog.setTitle("Uninstall ${plugin.name}?")
            .setDescription("This deletes the plugin and its zip. Its settings are kept.")
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                RepoInstaller.uninstall(plugin.name)
                if (open) applyFilters()
            }
        dialog.show(manager, "FixesPluginBrowserUninstall")
    }

    // endregion

    private companion object {
        /** Cards drawn at a time. */
        const val PAGE = 25

        const val STATUS_KEY = "pluginBrowserShow"
        const val ORDER_KEY = "pluginBrowserSort"
        const val HIDE_REPLACED_KEY = "pluginBrowserHideReplaced"

        const val SUBTITLE = "Aliucord plugin repository"
        const val PINNED_TAG = "fixes_plugin_browser_search"

        /** The filter button's menu item id: anything that doesn't clash with the page's other header buttons. */
        const val FILTER_ITEM = 0x46504c42
    }
}
