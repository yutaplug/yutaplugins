package com.github.yutaplug.fixes

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SelectDialog
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.ChangelogUtils
import com.discord.utilities.drawable.DrawableCompat
import com.discord.views.SearchInputView
import com.discord.views.segmentedcontrol.CardSegment
import com.discord.views.segmentedcontrol.SegmentedControlContainer
import com.github.yutaplug.fixes.logs.AppLog
import com.github.yutaplug.fixes.logs.LogOutput
import com.github.yutaplug.fixes.replacedplugins.ReplacedPluginsPage
import com.lytefast.flexinput.R
import java.util.Locale

/** The plugin settings: a tab per [Category], each with its explanation and its fixes' switches, then Logs. */
class FixesSettings(private val plugin: Fixes) : SettingsPage() {
    /** Where the open tab's content goes, below the tabs. */
    private lateinit var content: LinearLayout

    /** Makes the fixes' rows into [content]. */
    private lateinit var rows: FixRows

    /** The warning about enabled plugins that Fixes replaces, between the tabs and [content]. */
    private lateinit var warning: LinearLayout

    /** What's typed in the search box, lowercase; while it's not empty, matches from every tab show instead of one tab. */
    private var searching = ""

    /** The search box's text as typed, put back when the page's view is made again. */
    private var typed = ""

    /** Whether it was opened for one option ([searchFor]), which shows also when the filter would hide it. */
    private var openedForOne = false

    /** Opens the page with [text] in the search box. Called before it's opened. */
    internal fun searchFor(text: String) {
        typed = text
        openedForOne = true
    }

    /**
     * Whether [content] shows the search's matches. Picking a tab keeps the search: an option tab scrolls the matches
     * to its section, and Logs shows the Logs tab with the text left in the box for the next option tab.
     */
    private var resultsShown = false

    /** Each category's header in the shown matches, to scroll to when its tab is picked. */
    private val matchHeaders = HashMap<Category, View>()

    /**
     * Each fix's rows (its switch, then its extra rows), made once and moved between tabs and search results:
     * inflating a switch for every match on each typed letter made the search lag. Emptied by [redraw], when
     * what they show may have changed.
     */
    private val builtRows = HashMap<Fix, List<View>>()

    /** Each fix's searchable text, lowercase. */
    private val searchTexts = HashMap<Fix, String>()

    /** Runs the search once typing pauses, not on every letter. */
    private val searchDelay = android.os.Handler(android.os.Looper.getMainLooper())
    private val runSearch = Runnable {
        if (pageOpen) {
            show()
            scrollToStart()
        }
    }

    /** What's about replaced plugins, above the options ([addReplacedPluginControls]). Hidden among a search's matches. */
    private lateinit var replacedControls: LinearLayout

    private var scrollbar: PageScrollbar? = null

    /** Whether the page is open: Aliucord's proxy never adds it, so `isAdded` is always false (see CLAUDE.md). */
    private var pageOpen = false

    /** The tab shown when not searching. */
    private var openTab = 0

    /** Which fixes the tabs and search list: all, only the ones on, or only the ones off. Picked in the header. */
    private var shown = SHOW_ALL

    private fun passesFilter(fix: Fix): Boolean = when (shown) {
        SHOW_ON -> fix.disabledReason == null && plugin.isFixActive(fix)
        SHOW_OFF -> fix.disabledReason != null || !plugin.isFixActive(fix)
        else -> true
    }

    /** An info button in the header, left of the changelog button: says how Fixes is made. */
    private fun addAboutButton() {
        val menu = headerBar.menu
        menu.findItem(ABOUT_ITEM)?.let { menu.removeItem(ABOUT_ITEM) }
        val icon = Utils.getResId("ic_info_24dp", "drawable")
        if (icon == 0) return
        val item = menu.add(android.view.Menu.NONE, ABOUT_ITEM, android.view.Menu.NONE, "About")
        item.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        val context = linearLayout.context
        item.icon = DrawableCompat.getDrawable(context, icon, ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
        item.setOnMenuItemClickListener {
            hostActivity()?.let { showAbout(it.supportFragmentManager) }
            true
        }
    }

    private fun showAbout(manager: androidx.fragment.app.FragmentManager) {
        val dialog = ConfirmDialog()
        dialog.setTitle("Made with AI")
            .setDescription(
                "The code of Fixes was written with AI, but it relies heavily on work done by people:\n\n" +
                    "• Discord 126.21's own code, decompiled. It shows how the app works and what has to be changed, " +
                    "and most of what Fixes adds is built from the app's own layouts, icons and styles.\n\n" +
                    "• The Discord docs, both the official ones and the unofficial ones at docs.discord.food, where " +
                    "people write down how Discord's newer features work.\n\n" +
                    "• Aliucord, the mod that makes plugins possible, and its source code.\n\n" +
                    "• The people who use Fixes, whose bug reports, logs and suggestions decide a lot of what gets " +
                    "fixed and added.\n\n" +
                    "All options are written from scratch, also the ones that replace another plugin. No code is " +
                    "copied from other plugins or mods. The only code from others in Fixes is three open source " +
                    "libraries: BouncyCastle, for the encryption of calls, Google's Media3, for playing embeds, and " +
                    "Google's Brotli decoder, for a font.\n\n" +
                    "The AI doesn't decide on its own what goes into Fixes: a person picks the features, tries them " +
                    "out and releases the updates.\n\n" +
                    "Mistakes can still happen. If something doesn't work, please report it, with the log from the " +
                    "Logs tab if you can.",
            )
        dialog.show(manager, "FixesAbout")
        try {
            // Its buttons are there once it's shown. There's nothing to cancel.
            manager.executePendingTransactions()
            dialog.cancelButton.visibility = View.GONE
            ReplacePluginsDialog.makeBodyScroll(dialog)
        } catch (error: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not set up the About dialog", error)
        }
    }

    /**
     * A changelog button in the header, left of the filter button: the history icon of Aliucord's plugin cards,
     * opening the same changelog screen they do (Fixes' changelog, with a GitHub link at the bottom).
     */
    private fun addChangelogButton() {
        val menu = headerBar.menu
        menu.findItem(CHANGELOG_ITEM)?.let { menu.removeItem(CHANGELOG_ITEM) }
        val manifest = plugin.manifest
        val changelog = manifest.changelog ?: return
        if (changelog.trim().isEmpty()) return
        val item = menu.add(android.view.Menu.NONE, CHANGELOG_ITEM, android.view.Menu.NONE, "Changelog")
        item.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        val context = linearLayout.context
        val tint = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        item.icon = DrawableCompat.getDrawable(context, com.lytefast.flexinput.R.e.ic_history_white_24dp, tint)
        item.setOnMenuItemClickListener {
            val activity = hostActivity() ?: return@setOnMenuItemClickListener true
            val github = githubOf(manifest.updateUrl)
            val footer = if (github != null) {
                arrayOf(ChangelogUtils.FooterAction(com.lytefast.flexinput.R.e.ic_account_github_white_24dp, github))
            } else {
                emptyArray()
            }
            ChangelogUtils.show(activity, "Fixes v${manifest.version}", manifest.changelogMedia, changelog, *footer)
            true
        }
    }

    /** The GitHub repository a plugin's update link points into (raw.githubusercontent.com or jsDelivr). */
    private fun githubOf(updateUrl: String?): String? {
        val matcher = java.util.regex.Pattern
            .compile("^https://(?:raw\\.githubusercontent\\.com|cdn\\.jsdelivr\\.net/gh)/([^/]+)/([^/@]+)")
            .matcher(updateUrl ?: return null)
        return if (matcher.find()) "https://github.com/${matcher.group(1)}/${matcher.group(2)}" else null
    }

    /**
     * A filter button at the right of the header (Discord's filter icon), opening [SettingsFiltersSheet]. Highlighted
     * while some fixes are hidden.
     */
    private fun addFilterButton() {
        val menu = headerBar.menu
        menu.findItem(FILTER_ITEM)?.let { menu.removeItem(FILTER_ITEM) }
        val item = menu.add(android.view.Menu.NONE, FILTER_ITEM, android.view.Menu.NONE, "Show")
        item.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        showFilterState(item)
        item.setOnMenuItemClickListener {
            val activity = hostActivity() ?: return@setOnMenuItemClickListener true
            SettingsFiltersSheet(this).show(activity.supportFragmentManager, "FixesFilters")
            true
        }
    }

    internal val shownLabel get() = FILTER_LABELS[shown]

    /** Asks which fixes to list: all, the ones on, or the ones off. */
    internal fun pickShown(picked: () -> Unit) {
        val activity = hostActivity() ?: return
        SelectDialog().apply {
            title = "Show"
            items = FILTER_LABELS.toTypedArray()
            onResultListener = { index ->
                shown = index
                plugin.settings.setInt(FILTER, index)
                picked()
                if (pageOpen) {
                    headerBar.menu.findItem(FILTER_ITEM)?.let { showFilterState(it) }
                    show()
                }
            }
        }.show(activity.supportFragmentManager, "FixesFilter")
    }

    /** Whether turning on an option uninstalls the plugin it replaces instead of disabling it. */
    internal var uninstallsReplaced: Boolean
        get() = plugin.uninstallReplaced
        set(value) {
            plugin.uninstallReplaced = value
            // The notes under the options say "disables" or "uninstalls".
            if (pageOpen) redraw()
        }

    /** Whether there's a "Don't ask again" to forget. */
    internal val hasSilencedQuestions get() = plugin.hasSilencedQuestions

    /** Forgets every "Don't ask again", and shows the cards that were hidden with it. */
    internal fun askAgain() {
        plugin.askAgain()
        if (pageOpen) showConflictWarning()
    }

    /** Whether the tabs are hidden while there's text in the search box. */
    internal var hidesTabs: Boolean
        get() = plugin.settings.getBool(HIDE_TABS, false)
        set(value) {
            plugin.settings.setBool(HIDE_TABS, value)
            if (!pageOpen) return
            updateTabs()
            show()
        }

    /** Whether each tab opens where it was left instead of at its top, until the settings are closed. */
    internal var remembersScroll: Boolean
        get() = plugin.settings.getBool(REMEMBER_SCROLL, false)
        set(value) {
            plugin.settings.setBool(REMEMBER_SCROLL, value)
            leftAt.clear()
        }

    /** Whether the options are listed by the release they came in, newest at the top, instead of by name. */
    internal var newestFirst: Boolean
        get() = plugin.newestFirst
        set(value) {
            plugin.newestFirst = value
            leftAt.clear()
            if (!pageOpen) return
            show()
            scroller()?.scrollTo(0, 0)
        }

    /** How far down each tab was when it was left, for [remembersScroll]. */
    private val leftAt = HashMap<Int, Int>()

    private var tabBar: View? = null

    private fun updateTabs() {
        val hide = searching.isNotEmpty() && hidesTabs
        tabBar?.visibility = if (hide) View.GONE else View.VISIBLE
        // Without tabs there'd be no way from Logs back to the matches.
        if (hide) resultsShown = true
    }

    private fun showFilterState(item: android.view.MenuItem) {
        val context = linearLayout.context
        item.title = "Filters"
        val icon = Utils.getResId("ic_filter_list_white_24dp", "drawable")
        if (icon == 0) return
        val tint = if (shown == SHOW_ALL) {
            ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        } else {
            ThemeUi.color(context, "colorInteractiveActive", Color.WHITE)
        }
        item.icon = DrawableCompat.getDrawable(context, icon, tint)
        setActionBarSubtitle(if (shown == SHOW_ALL) "Plugin settings" else "Showing ${FILTER_LABELS[shown].lowercase(Locale.ROOT)} options")
    }

    /** The activity the page is shown in (see CLAUDE.md: the proxy never adds the page itself). */
    private fun hostActivity(): androidx.fragment.app.FragmentActivity? {
        var context: android.content.Context? = linearLayout.context
        while (context is android.content.ContextWrapper) {
            if (context is androidx.fragment.app.FragmentActivity) return context
            context = context.baseContext
        }
        return Utils.appActivity
    }

    /** The search box and tabs, kept at the top while the options scroll (see [pinnedArea]). */
    private lateinit var pinned: LinearLayout

    /**
     * A place under the page's toolbar, in its app bar, for the search box and tabs: the app bar doesn't scroll
     * with the page (its toolbar has no scroll flags), so they stay on screen while the options scroll under them.
     * Falls back to the top of the scrolling list if the page's layout isn't the expected one.
     */
    private fun pinnedArea(background: Int): LinearLayout {
        val context = requireContext()
        val area = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            tag = PINNED_TAG
            setBackgroundColor(background)
            setPadding(0, 0, 0, ThemeUi.dp(context, 4))
        }
        val appBar = headerBar.parent as? com.google.android.material.appbar.AppBarLayout
        if (appBar == null) {
            addView(area)
            return area
        }
        // The same view can be bound again: drop the last copy.
        appBar.findViewWithTag<View>(PINNED_TAG)?.let { appBar.removeView(it) }
        appBar.addView(area, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return area
    }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        pageOpen = true
        // A new view: the rows made for the last one belong to it.
        builtRows.clear()
        setActionBarTitle("Fixes")
        setActionBarSubtitle("Plugin settings")
        val context = requireContext()
        linearLayout.setPadding(0, 0, 0, ThemeUi.dp(context, 16))
        val background = ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY)
        linearLayout.setBackgroundColor(background)
        pinned = pinnedArea(background)
        val savedFilter = plugin.settings.getInt(FILTER, SHOW_ALL)
        shown = if (!openedForOne && savedFilter >= 0 && savedFilter < FILTER_LABELS.size) savedFilter else SHOW_ALL
        addAboutButton()
        addChangelogButton()
        addFilterButton()

        val searchField = addSearchBox()

        val categories = Category.values()
        // A tab per category, then Logs.
        val titles = categories.map { it.title } + LOGS_TITLE
        val saved = plugin.settings.getInt(OPEN_TAB, 0)
        val tabs = SegmentedTabs.make(context, titles)
        tabBar = tabs
        // Without the tabs only the first category can be shown.
        openTab = if (tabs != null && saved >= 0 && saved < titles.size) saved else 0
        tabs?.let {
            it.setOnSegmentSelectedChangeListener { index ->
                it.setSelectedIndex(index)
                plugin.settings.setInt(OPEN_TAB, index)
                noteScroll()
                openTab = index
                if (searching.isEmpty()) {
                    showTab(index)
                    scrollToStart()
                } else if (index < categories.size) {
                    // The search stays: its matches, at this tab's section.
                    if (!resultsShown) {
                        resultsShown = true
                        showMatches(searching)
                    }
                    scrollToMatches(categories[index])
                } else {
                    resultsShown = false
                    showTab(index)
                    scrollToStart()
                }
            }
            it.a(openTab)
            pinned.addView(it)
        }
        replacedControls = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(replacedControls)
        addReplacedPluginControls()
        warning = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(warning)
        showConflictWarning()
        content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(content)
        rows = FixRows(plugin, content, { hostActivity()?.supportFragmentManager }, { redraw() })
        // Back from a fix's options page (a new view): the search is still there.
        if (typed.isNotEmpty()) searchField?.setText(typed)
        updateTabs()
        show()
        scrollToStart()
        scrollbar?.remove()
        scrollbar = scroller()?.let { PageScrollbar(it, linearLayout) }
    }

    /** Under the tabs: a red button that uninstalls every installed plugin Fixes replaces, after a warning listing them. */
    private fun addReplacedPluginControls() {
        val context = requireContext()
        val red = ContextCompat.getColor(context, Utils.getResId("status_red", "color"))
        val remove = compactRow("Remove all replaced plugins", "ic_delete_24dp", red)
        remove.setTextColor(red)
        remove.setOnClickListener {
            val installed = plugin.installedReplaced()
            if (installed.isEmpty()) {
                Utils.showToast("None of the plugins Fixes replaces are installed")
                remove.visibility = View.GONE
                return@setOnClickListener
            }
            val dialog = ConfirmDialog()
            dialog.setTitle("Remove all replaced plugins?")
                .setDescription(removalText(installed))
                .setIsDangerous(true)
                .setOnOkListener {
                    dialog.dismiss()
                    val removal = plugin.removeReplacedPlugins()
                    val done = removal.uninstalled
                    val message = if (done.isEmpty()) {
                        "Nothing could be uninstalled"
                    } else {
                        val on = removal.turnedOn.map { it.title }.distinct()
                        "Uninstalled " + done.joinToString(", ") + (if (on.isEmpty()) "" else ". Turned on " + on.joinToString(", "))
                    }
                    Utils.showToast(message, true)
                    if (plugin.installedReplaced().isEmpty()) remove.visibility = View.GONE
                    showConflictWarning()
                    redraw()
                }
                .show(parentFragmentManager, "FixesRemoveReplaced")
            // A long list of names would push the buttons off the screen.
            try {
                parentFragmentManager.executePendingTransactions()
                ReplacePluginsDialog.makeBodyScroll(dialog)
            } catch (error: Throwable) {
                com.aliucord.Logger("Fixes").error("Could not make the plugin list scroll", error)
            }
        }
        remove.visibility = if (plugin.installedReplaced().isEmpty()) View.GONE else View.VISIBLE
        replacedControls.addView(remove)
    }

    /** The way back to the plugins Fixes replaces, from the filter menu. */
    internal fun openReplacedPlugins() {
        if (pageOpen) Utils.openPageWithProxy(requireContext(), ReplacedPluginsPage(plugin) { replacedPluginsChanged() })
    }

    /** Smaller than a full settings row: a compact line above the options, with [iconName] in [color]. */
    private fun compactRow(title: String, iconName: String, color: Int): TextView {
        val context = requireContext()
        return TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon).apply {
            text = title
            val icon = Utils.getResId(iconName, "drawable")
            if (icon != 0) {
                val size = ThemeUi.dp(context, 20)
                val drawable = DrawableCompat.getDrawable(context, icon, color)
                drawable?.setBounds(0, 0, size, size)
                setCompoundDrawablesRelative(drawable, null, null, null)
            }
            val ripple = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0) {
                background = context.getDrawable(ripple.resourceId)
            }
            isClickable = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            minHeight = 0
            minimumHeight = 0
            val vertical = ThemeUi.dp(context, 8)
            setPaddingRelative(paddingStart, vertical, paddingEnd, vertical)
        }
    }

    /** Plugins or options were turned on or off on the replaced plugins' page, which this one is still behind. */
    private fun replacedPluginsChanged() {
        if (!pageOpen) return
        replacedControls.removeAllViews()
        addReplacedPluginControls()
        redraw()
    }

    /**
     * What removing [installed] does. Disabled plugins are named apart: their options aren't turned on, and the card
     * about options that are off ([showOffSuggestion]) leaves them out too.
     */
    private fun removalText(installed: List<String>): String {
        val text = StringBuilder(
            "This uninstalls ${names(installed)}. \"Get replaced plugins back\" in the filter menu can download most of them again, but " +
                "some aren't offered anywhere anymore. Disable a plugin instead if you may want it back.",
        )
        val options = plugin.optionsTakingOver().map { it.title }
        if (options.isNotEmpty()) text.append("\n\nIt also turns on ${names(options)} in Fixes, so you don't lose what the plugins did.")
        val enabled = LegacyPlugins.enabled(installed)
        val disabled = installed.filter { it !in enabled }
        if (disabled.isNotEmpty()) {
            val one = disabled.size == 1
            // The first line already names them all when every one is disabled.
            val which = if (enabled.isNotEmpty()) names(disabled) else if (one) "It" else "They"
            text.append("\n\n$which ${if (one) "is" else "are"} disabled, so ")
                .append(if (one) "the option replacing it stays as it is." else "the options replacing them stay as they are.")
        }
        return text.toString()
    }

    /** Discord's own search box (as in its channel picker), above the tabs. Returns its text field. */
    private fun addSearchBox(): EditText? {
        val context = requireContext()
        return try {
            val box = SearchInputView(context, null)
            box.setHint("Search options")
            val field = box.editText as EditText
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

                override fun afterTextChanged(text: Editable?) {
                    val now = text?.toString() ?: ""
                    typed = now
                    box.b(now)
                    val wanted = now.trim().lowercase(Locale.ROOT)
                    if (wanted == searching) return
                    searching = wanted
                    noteScroll()
                    resultsShown = wanted.isNotEmpty()
                    updateTabs()
                    searchDelay.removeCallbacks(runSearch)
                    // Clearing the box shows the tab at once; typing waits for a pause.
                    if (wanted.isEmpty()) runSearch.run() else searchDelay.postDelayed(runSearch, SEARCH_PAUSE_MS)
                }
            })
            val side = ThemeUi.dp(context, 12)
            pinned.addView(box)
            (box.layoutParams as? ViewGroup.MarginLayoutParams)?.setMargins(side, side, side, ThemeUi.dp(context, 4))
            field
        } catch (error: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not add the search box", error)
            null
        }
    }

    /** Makes the fixes' rows again (what they say may have changed), then shows them. */
    private fun redraw() {
        builtRows.clear()
        // A fix turned on or a plugin removed can end a notice above the options.
        if (::warning.isInitialized) showConflictWarning()
        show()
    }

    /** Shows the search's matches, or the open tab when not searching (or on Logs, which keeps the search). */
    private fun show() {
        if (resultsShown && searching.isNotEmpty()) showMatches(searching) else showTab(openTab)
    }

    /** Scrolls the shown matches to [category]'s section, or says there are none in it. */
    private fun scrollToMatches(category: Category) {
        val header = matchHeaders[category]
        if (header == null) {
            Utils.showToast("No ${category.title} options match \"$searching\"")
            return
        }
        val scrollView = scroller() ?: return
        scrollView.fling(0)
        // After layout, so the header has its place in the scrolling list.
        scrollView.post {
            if (!pageOpen || header.parent == null) return@post
            val place = android.graphics.Rect()
            header.getDrawingRect(place)
            scrollView.offsetDescendantRectToMyCoords(header, place)
            scrollView.scrollTo(0, place.top)
        }
    }

    /** What scrolls the page: Aliucord's settings pages are all in one. */
    private fun scroller() = linearLayout.parent as? NestedScrollView

    /** Keeps how far down the open tab is, before something else is shown. */
    private fun noteScroll() {
        if (!resultsShown && remembersScroll) leftAt[openTab] = scroller()?.scrollY ?: return
    }

    /** To the top of what's shown, or to where the open tab was left with [remembersScroll]. */
    private fun scrollToStart() {
        val scroller = scroller() ?: return
        // Ends a fling that's still going, which would carry on from there.
        scroller.fling(0)
        scroller.scrollTo(0, 0)
        val tab = openTab
        val place = if (resultsShown || !remembersScroll) 0 else leftAt[tab] ?: 0
        if (place == 0) return
        // Once the tab's options have their size and before they're drawn, so the top doesn't flash by.
        scroller.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                scroller.viewTreeObserver.removeOnPreDrawListener(this)
                if (pageOpen && !resultsShown && openTab == tab) scroller.scrollTo(0, place)
                return true
            }
        })
    }

    override fun onDestroyView() {
        // The page's view is made again after one of a fix's own pages.
        noteScroll()
        pageOpen = false
        scrollbar = null
        tabBar = null
        searchDelay.removeCallbacks(runSearch)
        builtRows.clear()
        matchHeaders.clear()
        super.onDestroyView()
    }

    /**
     * Every group and fix that matches [wanted], under its tab's name: a group by its name or description, a fix by its
     * name, description, options or the plugins it replaces. The groups come first.
     */
    private fun showMatches(wanted: String) {
        replacedControls.visibility = View.GONE
        content.removeAllViews()
        matchHeaders.clear()
        var found = 0
        for (category in Category.values()) {
            val listed = plugin.fixes.filter { !it.secret && it.category == category && passesFilter(it) }
            val groups = listed.mapNotNull { it.group }.distinct()
                .filter { "${it.title}\n${it.explanation}".lowercase(Locale.ROOT).contains(wanted) }
                .sortedBy { it.title }
            val matching = listed.filter { matches(it, wanted) }.sortedWith(FixAges.order(newestFirst))
            if (groups.isEmpty() && matching.isEmpty()) continue
            val header = TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_Header).apply { text = category.title }
            matchHeaders[category] = header
            content.addView(header, LinearLayout.LayoutParams(-1, -2))
            for (group in groups) addGroup(group)
            for (fix in matching) addFix(fix)
            found += groups.size + matching.size
        }
        if (found == 0) {
            subtext(if (shown == SHOW_ALL) "Nothing matches \"$wanted\"." else "No ${FILTER_LABELS[shown].lowercase(Locale.ROOT)} options match \"$wanted\".")
        }
    }

    private fun matches(fix: Fix, wanted: String): Boolean =
        searchTexts.getOrPut(fix) {
            val all = StringBuilder()
            all.append(fix.title).append('\n').append(fix.description)
            for (name in fix.replaces) all.append('\n').append(name)
            for (option in fix.fixOptions) all.append('\n').append(option.title).append('\n').append(option.description)
            for (choice in fix.fixChoices) all.append('\n').append(choice.title)
            for (action in fix.fixActions) all.append('\n').append(action.title)
            all.toString().lowercase(Locale.ROOT)
        }.contains(wanted)

    /**
     * A warning card under the tabs while plugins that Fixes replaces are still enabled (until "Don't ask again").
     * Tapping it opens the replacement dialog. It's Discord's own notice card, from its Nitro settings.
     */
    private fun showConflictWarning() {
        warning.removeAllViews()
        showStartupCrashTip()
        showOffSuggestion()
        if (plugin.conflictWarningHidden) return
        val conflicts = plugin.conflicts()
        if (conflicts.isEmpty()) return
        val names = conflicts.map { it.plugin }
        val message = if (names.size == 1) {
            "The ${names[0]} plugin is still enabled, so the Fixes option replacing it stays off. " +
                "Tap to disable or uninstall it."
        } else {
            "The ${names(names)} plugins are still enabled, so the Fixes options replacing them stay off. " +
                "Tap to disable or uninstall them."
        }
        addNotice(message, "ic_warning_circle_24dp", "status_yellow") {
            val choices = plugin.conflicts()
            if (choices.isEmpty()) {
                showConflictWarning()
                return@addNotice
            }
            ReplacePluginsDialog.show(parentFragmentManager, choices) { answer ->
                plugin.answerReplace(answer, choices)
                if (!pageOpen) return@show
                showConflictWarning()
                // Redrawn, since the replaced plugins' notes under the switches may be gone.
                if (searching.isNotEmpty() || openTab < Category.values().size) redraw()
            }
        }
    }

    /** A card that points to the patcher's fix for the crash at startup ([StartupCrashTip]). */
    private fun showStartupCrashTip() {
        if (plugin.settings.getBool(StartupCrashTip.DISMISSED, false)) return
        addNotice(StartupCrashTip.MESSAGE, "ic_info_24dp", "brand_500") {
            val manager = hostActivity()?.supportFragmentManager ?: return@addNotice
            StartupCrashTip.explain(manager) {
                plugin.settings.setBool(StartupCrashTip.DISMISSED, true)
                if (pageOpen) showConflictWarning()
            }
        }
    }

    /**
     * A card for enabled plugins that Fixes replaces while the fix replacing them is off ([Fixes.offReplacements]):
     * nothing takes over from them, so it offers to turn those fixes on (which disables or uninstalls the plugins).
     */
    private fun showOffSuggestion() {
        val found = plugin.offReplacements()
        if (found.isEmpty()) return
        val fixesOff = found.map { it.second }.distinct()
        val message = if (found.size == 1) {
            "You have the ${found[0].first} plugin, and Fixes' ${fixesOff[0].title} option, which replaces it, is " +
                "off. Tap to turn it on."
        } else {
            "You have the ${names(found.map { it.first })} plugins, and the Fixes options that replace them are " +
                "off. Tap to turn them on."
        }
        addNotice(message, "ic_info_24dp", "brand_500") { askTurnOn(found) }
    }

    private fun askTurnOn(found: List<Pair<String, Fix>>) {
        val fixesOff = found.map { it.second }.distinct()
        val plugins = found.map { it.first }
        val lines = fixesOff.joinToString("\n") { fix ->
            "• ${fix.title}, replacing " + names(found.filter { it.second === fix }.map { it.first })
        }
        val action = if (plugin.uninstallReplaced) "uninstalled" else "disabled"
        val dialog = ConfirmDialog()
        dialog.setTitle(if (fixesOff.size == 1) "Turn on ${fixesOff[0].title}?" else "Turn on these options?")
            .setDescription(
                "$lines\n\nThe ${if (plugins.size == 1) "plugin is" else "plugins are"} $action, and Fixes does " +
                    "what ${if (plugins.size == 1) "it" else "they"} did. Plugins that were merged into Fixes no " +
                    "longer get updates of their own.",
            )
            .setOnOkListener {
                dialog.dismiss()
                for (fix in fixesOff) {
                    plugin.setFixEnabled(fix, true)
                    // It does nothing until something is picked there.
                    if (fix.onlyOptions) Utils.openPageWithProxy(requireContext(), FixOptionsPage(plugin, fix))
                }
                if (pageOpen) redraw()
            }
        dialog.show(parentFragmentManager, "FixesTurnOnReplacements")
        try {
            parentFragmentManager.executePendingTransactions()
            dialog.okButton.setText("Turn on")
            dialog.cancelButton.setText("Not now")
            ReplacePluginsDialog.makeBodyScroll(dialog)
            ReplacePluginsDialog.addNeverButton(dialog) {
                dialog.dismiss()
                plugin.dismissSuggestions(plugins)
                if (pageOpen) showConflictWarning()
            }
        } catch (error: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not set up the suggestion's buttons", error)
        }
    }

    /** Discord's own notice card (from its Nitro settings) under the tabs, with [iconName] in [colorName]. */
    private fun addNotice(message: String, iconName: String, colorName: String, onClick: () -> Unit) {
        val context = requireContext()
        try {
            val card = LayoutInflater.from(context)
                .inflate(Utils.getResId("widget_settings_premium_price_change_notice", "layout"), warning, false)
            val text = card.findViewById<TextView>(Utils.getResId("textview", "id"))
            text.text = message
            val icon = Utils.getResId(iconName, "drawable")
            val color = Utils.getResId(colorName, "color")
            if (icon != 0 && color != 0) {
                val tint = ContextCompat.getColor(context, color)
                text.setCompoundDrawablesRelativeWithIntrinsicBounds(DrawableCompat.getDrawable(context, icon, tint), null, null, null)
            }
            val ripple = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0) {
                text.background = context.getDrawable(ripple.resourceId)
            }
            text.isClickable = true
            text.setOnClickListener { onClick() }
            (card.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = ThemeUi.dp(context, 8)
            warning.addView(card)
        } catch (error: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not show a notice", error)
        }
    }

    private fun showTab(index: Int) {
        replacedControls.visibility = View.VISIBLE
        val categories = Category.values()
        if (index < categories.size) showCategory(categories[index]) else showLogs()
    }

    /**
     * The Logs tab. The app's log (a summary of the phone, the app and the plugins, then what everything wrote while
     * it ran) is shared or saved from here, and nothing else, so there's one obvious thing to send. Secrets are hidden.
     */
    private fun showLogs() {
        content.removeAllViews()
        subtext(
            "The app's log is what Fixes, your other plugins and Discord write while the app runs, including just " +
                "before a crash, after your phone and Android version, the app's and Fixes' versions, which options " +
                "are on and your plugins. Send it when something doesn't work. Tokens, passwords, emails, link " +
                "parameters and IP addresses are hidden; messages and names aren't, so look it over before posting " +
                "it in public.",
        )
        // Collected off the main thread, so with the app context taken now.
        val appContext = requireContext().applicationContext
        val phoneLog = { AppLog.collect(appContext, plugin) }
        rows.onCard {
            row("Share log", "ic_share_24dp") { LogOutput.share(requireActivity(), "fixes-log", phoneLog) }
            row("Save log to Downloads", "ic_file_download_white_24dp") { LogOutput.save(requireContext(), "fixes-log", phoneLog) }
        }
    }

    /** A row of a tab, a [Fix] or a [FixGroup], with what it's sorted by: [age] (higher is newer), then [name]. */
    private class Entry(val age: Int, val name: String, val entry: Any)

    private fun showCategory(category: Category) {
        content.removeAllViews()
        subtext(category.explanation)
        val listed = plugin.fixes.filter { !it.secret && it.category == category && passesFilter(it) }
        // A group's fixes are one row, sorted by the group's name among the others (and its newest fix, with Newest
        // first); shown while any of them is listed.
        val newest = newestFirst
        val entries = ArrayList<Entry>()
        val groups = LinkedHashMap<FixGroup, MutableList<Fix>>()
        for (fix in listed) {
            val group = fix.group
            if (group == null) entries.add(Entry(if (newest) FixAges.of(fix) else 0, fix.title.lowercase(), fix)) else groups.getOrPut(group) { ArrayList() }.add(fix)
        }
        for ((group, fixes) in groups) {
            var age = 0
            if (newest) for (fix in fixes) age = Math.max(age, FixAges.of(fix))
            entries.add(Entry(age, group.title.lowercase(), group))
        }
        val order = Comparator<Entry> { a, b ->
            if (a.age != b.age) b.age.compareTo(a.age) else a.name.compareTo(b.name)
        }
        for (listing in entries.sortedWith(order)) {
            when (val entry = listing.entry) {
                is Fix -> addFix(entry)
                is FixGroup -> addGroup(entry)
            }
        }
        if (listed.isEmpty() && shown != SHOW_ALL) {
            subtext("No ${FILTER_LABELS[shown].lowercase(Locale.ROOT)} options in ${category.title}.")
        }
        if (category == Category.BACKPORTS && shown == SHOW_ALL) subtext("More backports coming soon...")
    }

    private fun addGroup(group: FixGroup) = rows.addGroup(group, plugin.fixes.filter { it.isListedIn(group) })

    /** [fix]'s rows, made the first time and moved here after that. */
    private fun addFix(fix: Fix) {
        builtRows[fix]?.let { rows ->
            for (row in rows) {
                (row.parent as? ViewGroup)?.removeView(row)
                content.addView(row)
            }
            return
        }
        val first = content.childCount
        makeFix(fix)
        val rows = ArrayList<View>()
        var i = first
        while (i < content.childCount) rows.add(content.getChildAt(i++))
        builtRows[fix] = rows
    }

    private fun makeFix(fix: Fix) = rows.addFix(fix)

    /** "A", "A and B", or "A, B and C". */
    private fun names(plugins: List<String>): String = FixRows.names(plugins)

    /** Text in the style of Discord's settings descriptions. */
    private fun subtext(text: String) = rows.subtext(text)

    /** A native settings row, as in Discord's own settings. */
    private fun row(title: String, icon: String, action: () -> Unit): TextView = rows.row(title, icon, action)

    private companion object {
        const val OPEN_TAB = "settingsOpenTab"
        const val HIDE_TABS = "settingsHideTabs"
        const val REMEMBER_SCROLL = "settingsRememberScroll"
        const val LOGS_TITLE = "Logs"
        const val PINNED_TAG = "FixesSettingsPinned"
        const val SEARCH_PAUSE_MS = 200L
        const val FILTER = "settingsFilter"
        const val SHOW_ALL = 0
        const val SHOW_ON = 1
        const val SHOW_OFF = 2
        val FILTER_LABELS = listOf("All", "Enabled", "Disabled")

        /** The filter button's menu id; the page's menu has no other items with ids. */
        const val FILTER_ITEM = 0x46495854
        const val CHANGELOG_ITEM = 0x46495855
        const val ABOUT_ITEM = 0x46495856
    }
}
