package com.github.yutaplug.fixes

import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SelectDialog
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.ChangelogUtils
import com.discord.utilities.drawable.DrawableCompat
import com.discord.views.CheckedSetting
import com.discord.views.SearchInputView
import com.discord.views.segmentedcontrol.CardSegment
import com.discord.views.segmentedcontrol.SegmentedControlContainer
import com.github.yutaplug.fixes.markdown.ModernMarkdown
import com.github.yutaplug.fixes.markdown.MarkdownPage
import com.github.yutaplug.fixes.logs.AppLog
import com.github.yutaplug.fixes.logs.LogOutput
import com.github.yutaplug.fixes.updater.UpdaterFix
import com.github.yutaplug.fixes.voice.VoiceChanger
import com.github.yutaplug.fixes.voice.VoiceChangerPage
import com.github.yutaplug.fixes.voice.VoiceFix
import com.lytefast.flexinput.R
import java.util.Locale

/** The plugin settings: a tab per [Category], each with its explanation and its fixes' switches, then Logs. */
class FixesSettings(private val plugin: Fixes) : SettingsPage() {
    /** Where the open tab's content goes, below the tabs. */
    private lateinit var content: LinearLayout

    /** The warning about enabled plugins that Fixes replaces, between the tabs and [content]. */
    private lateinit var warning: LinearLayout

    /** What's typed in the search box, lowercase; while it's not empty, matches from every tab show instead of one tab. */
    private var searching = ""

    /** The search box's text as typed, put back when the page's view is made again. */
    private var typed = ""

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
    private val runSearch = Runnable { if (pageOpen) show() }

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
     * A filter button at the right of the header (Discord's filter icon), opening a list to pick All, Enabled or
     * Disabled. Highlighted while it hides some fixes.
     */
    private fun addFilterButton() {
        val menu = headerBar.menu
        menu.findItem(FILTER_ITEM)?.let { menu.removeItem(FILTER_ITEM) }
        val item = menu.add(android.view.Menu.NONE, FILTER_ITEM, android.view.Menu.NONE, "Show")
        item.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        showFilterState(item)
        item.setOnMenuItemClickListener {
            val activity = hostActivity() ?: return@setOnMenuItemClickListener true
            SelectDialog().apply {
                title = "Show"
                items = FILTER_LABELS.toTypedArray()
                onResultListener = { index ->
                    shown = index
                    plugin.settings.setInt(FILTER, index)
                    if (pageOpen) {
                        showFilterState(item)
                        show()
                    }
                }
            }.show(activity.supportFragmentManager, "FixesFilter")
            true
        }
    }

    private fun showFilterState(item: android.view.MenuItem) {
        val context = linearLayout.context
        item.title = "Show: " + FILTER_LABELS[shown]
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
        shown = if (savedFilter >= 0 && savedFilter < FILTER_LABELS.size) savedFilter else SHOW_ALL
        addChangelogButton()
        addFilterButton()

        val searchField = addSearchBox()

        val categories = Category.values()
        // A tab per category, then Logs.
        val titles = categories.map { it.title } + LOGS_TITLE
        val saved = plugin.settings.getInt(OPEN_TAB, 0)
        val tabs = SegmentedTabs.make(context, titles)
        // Without the tabs only the first category can be shown.
        openTab = if (tabs != null && saved >= 0 && saved < titles.size) saved else 0
        tabs?.let {
            it.setOnSegmentSelectedChangeListener { index ->
                it.setSelectedIndex(index)
                plugin.settings.setInt(OPEN_TAB, index)
                openTab = index
                if (searching.isEmpty()) {
                    showTab(index)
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
                }
            }
            it.a(openTab)
            pinned.addView(it)
        }
        addReplacedPluginControls()
        warning = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(warning)
        showConflictWarning()
        content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(content)
        // Back from a fix's options page (a new view): the search is still there.
        if (typed.isNotEmpty()) searchField?.setText(typed)
        show()
    }

    /**
     * Under the tabs, kept small: whether turning on an option uninstalls the plugin it replaces instead of disabling it, and a
     * red button that uninstalls every installed plugin Fixes replaces, after a warning listing them.
     */
    private fun addReplacedPluginControls() {
        val context = requireContext()
        val uninstall = Utils.createCheckedSetting(
            context,
            CheckedSetting.ViewType.SWITCH,
            "Uninstall replaced plugins",
            "Instead of disabling them when you turn on an option.",
        )
        uninstall.isChecked = plugin.uninstallReplaced
        uninstall.setOnCheckedListener { checked ->
            plugin.uninstallReplaced = checked
            // The notes under the options say "disables" or "uninstalls".
            redraw()
        }
        addView(uninstall)
        val red = ContextCompat.getColor(context, Utils.getResId("status_red", "color"))
        val remove = TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon).apply {
            text = "Remove all replaced plugins"
            setTextColor(red)
            val icon = Utils.getResId("ic_delete_24dp", "drawable")
            if (icon != 0) {
                val size = ThemeUi.dp(context, 20)
                val drawable = DrawableCompat.getDrawable(context, icon, red)
                drawable?.setBounds(0, 0, size, size)
                setCompoundDrawablesRelative(drawable, null, null, null)
            }
            val ripple = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0) {
                background = context.getDrawable(ripple.resourceId)
            }
            isClickable = true
            // Smaller than a full settings row: a compact line under the switch.
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            minHeight = 0
            minimumHeight = 0
            val vertical = ThemeUi.dp(context, 8)
            setPaddingRelative(paddingStart, vertical, paddingEnd, vertical)
        }
        remove.setOnClickListener {
            val installed = plugin.installedReplaced()
            if (installed.isEmpty()) {
                Utils.showToast("None of the plugins Fixes replaces are installed")
                remove.visibility = View.GONE
                return@setOnClickListener
            }
            val dialog = ConfirmDialog()
            dialog.setTitle("Remove all replaced plugins?")
                .setDescription(
                    "This uninstalls ${names(installed)}, enabled or not, and turns on the Fixes options that " +
                        "replace " + (if (installed.size == 1) "it" else "them") + ". To use one again, you'll have " +
                        "to download it again.",
                )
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
        }
        remove.visibility = if (plugin.installedReplaced().isEmpty()) View.GONE else View.VISIBLE
        addView(remove)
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
                    resultsShown = wanted.isNotEmpty()
                    searchDelay.removeCallbacks(runSearch)
                    // Clearing the box shows the tab at once; typing waits for a pause.
                    if (wanted.isEmpty()) show() else searchDelay.postDelayed(runSearch, SEARCH_PAUSE_MS)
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
        var scroller: android.view.ViewParent? = content.parent
        while (scroller != null && scroller !is android.widget.ScrollView && scroller !is androidx.core.widget.NestedScrollView) {
            scroller = scroller.parent
        }
        val scrollView = scroller as? ViewGroup ?: return
        // After layout, so the header has its place in the scrolling list.
        scrollView.post {
            if (!pageOpen || header.parent == null) return@post
            val place = android.graphics.Rect()
            header.getDrawingRect(place)
            scrollView.offsetDescendantRectToMyCoords(header, place)
            scrollView.scrollTo(0, place.top)
        }
    }

    override fun onDestroyView() {
        pageOpen = false
        searchDelay.removeCallbacks(runSearch)
        builtRows.clear()
        matchHeaders.clear()
        super.onDestroyView()
    }

    /** Every fix that matches [wanted] (its name, description, options or the plugins it replaces), under its tab's name. */
    private fun showMatches(wanted: String) {
        content.removeAllViews()
        matchHeaders.clear()
        var found = 0
        for (category in Category.values()) {
            val matching = plugin.fixes
                .filter { it.category == category && passesFilter(it) && matches(it, wanted) }
                .sortedBy { it.title.lowercase() }
            if (matching.isEmpty()) continue
            val header = TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_Header).apply { text = category.title }
            matchHeaders[category] = header
            content.addView(header, LinearLayout.LayoutParams(-1, -2))
            for (fix in matching) addFix(fix)
            found += matching.size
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

    /**
     * A card for installed plugins that Fixes replaces while the fix replacing them is off ([Fixes.offReplacements]):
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
                for (fix in fixesOff) plugin.setFixEnabled(fix, true)
                if (pageOpen) redraw()
            }
        dialog.show(parentFragmentManager, "FixesTurnOnReplacements")
        try {
            parentFragmentManager.executePendingTransactions()
            dialog.okButton.setText("Turn on")
            dialog.cancelButton.setText("Not now")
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
        row("Share log", "ic_share_24dp") { LogOutput.share(requireActivity(), "fixes-log", phoneLog) }
        row("Save log to Downloads", "ic_file_download_white_24dp") { LogOutput.save(requireContext(), "fixes-log", phoneLog) }
    }

    private fun showCategory(category: Category) {
        content.removeAllViews()
        subtext(category.explanation)
        val listed = plugin.fixes.filter { it.category == category && passesFilter(it) }.sortedBy { it.title.lowercase() }
        for (fix in listed) addFix(fix)
        if (listed.isEmpty() && shown != SHOW_ALL) {
            subtext("No ${FILTER_LABELS[shown].lowercase(Locale.ROOT)} options in ${category.title}.")
        }
        if (category == Category.BACKPORTS && shown == SHOW_ALL) subtext("More backports coming soon...")
    }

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

    private fun makeFix(fix: Fix) {
        val context = requireContext()
        val replaced = plugin.enabledReplaced(fix)
        val subtext = SpannableStringBuilder().apply {
            fix.disabledReason?.let { append("⚠ ").append(it).append("\n\n") }
            fix.warning?.let { append("⚠ ").append(it).append("\n\n") }
            append(fix.description)
            // The plugins it takes the place of, in bold.
            val plugins = fix.replacedPlugins.distinct()
            if (plugins.isNotEmpty()) {
                append("\n\n")
                val start = length
                append("Replaces ").append(names(plugins))
                setSpan(StyleSpan(Typeface.BOLD), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (replaced.isNotEmpty()) {
                val them = if (replaced.size == 1) "plugin is" else "plugins are"
                append("\n\nYour ").append(names(replaced)).append(" $them enabled. Turning this on ${if (plugin.uninstallReplaced) "uninstalls" else "disables"} ")
                append(if (replaced.size == 1) "it." else "them.")
            }
            if (fix.requiresRestart) append("\n\nTurning this on or off needs a restart.")
        }
        val switch = Utils.createCheckedSetting(context, CheckedSetting.ViewType.SWITCH, fix.title, subtext)
        switch.isChecked = fix.disabledReason == null && plugin.isFixActive(fix)
        val reason = fix.disabledReason
        if (reason != null) {
            // Discord's own disabled switch: greyed out, and a tap shows the reason instead of toggling.
            switch.c(reason)
        } else {
            var reverting = false
            switch.setOnCheckedListener { checked ->
                if (reverting) return@setOnCheckedListener
                val confirm = confirmation(fix, replaced)
                if (!checked || confirm == null) {
                    plugin.setFixEnabled(fix, checked)
                    if (checked && replaced.isNotEmpty()) redraw()
                    return@setOnCheckedListener
                }
                // Stays off until it's confirmed.
                reverting = true
                switch.isChecked = false
                reverting = false
                val dialog = ConfirmDialog()
                dialog
                    .setTitle("Turn on ${fix.title}?")
                    .setDescription(confirm)
                    .setIsDangerous(fix.warning != null)
                    .setOnOkListener {
                        dialog.dismiss()
                        plugin.setFixEnabled(fix, true)
                        // Redrawn, since the plugin it replaced is now off (and the note about it is gone).
                        redraw()
                    }.show(parentFragmentManager, "FixConfirm")
            }
        }
        content.addView(switch)
        addExtraRows(fix)
    }

    /** What has to be confirmed before turning [fix] on, or null. */
    private fun confirmation(fix: Fix, replaced: List<String>): String? {
        val parts = ArrayList<String>()
        fix.warning?.let { parts.add(it) }
        if (replaced.isNotEmpty()) {
            parts.add("This ${if (plugin.uninstallReplaced) "uninstalls" else "disables"} the ${names(replaced)} plugin, since ${fix.title} replaces it.")
        }
        return if (parts.isEmpty()) null else parts.joinToString("\n\n")
    }

    /** "A", "A and B", or "A, B and C": commas between plugin names, "and" only before the last. */
    private fun names(plugins: List<String>): String =
        if (plugins.size < 2) plugins.joinToString("") else plugins.dropLast(1).joinToString(", ") + " and " + plugins.last()

    /** A fix's own rows under its switch: its options and tools. */
    private fun addExtraRows(fix: Fix) {
        if (fix.hasOptionsPage) {
            row("${fix.title} options", "ic_settings_grey_a60_24dp") {
                Utils.openPageWithProxy(requireContext(), FixOptionsPage(plugin, fix))
            }
        }
        when (fix) {
            is ModernMarkdown -> row("Markdown appearance", "ic_theme_24dp") {
                Utils.openPageWithProxy(requireContext(), MarkdownPage(plugin.settings, plugin.markdown))
            }
            is UpdaterFix -> row("Open updater", "ic_file_download_white_24dp") { UpdaterFix.openUpdater(requireContext()) }
            is VoiceFix -> {
                lateinit var label: TextView
                label = row(voiceChangerTitle(), "ic_mic_grey_24dp") { pickVoiceChanger(label) }
            }
        }
    }

    private fun voiceChangerTitle(): String {
        VoiceChanger.load(plugin.settings)
        return "Voice changer: " + VoiceChanger.tuning.title()
    }

    /** [VoiceChanger]'s settings page; the row shows the effect picked there. */
    private fun pickVoiceChanger(label: TextView) {
        Utils.openPageWithProxy(requireContext(), VoiceChangerPage(plugin.settings) { label.text = voiceChangerTitle() })
    }

    /** Text in the style of Discord's settings descriptions. */
    private fun subtext(text: String) {
        content.addView(
            TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_SubText).apply { this.text = text },
            LinearLayout.LayoutParams(-1, -2),
        )
    }

    /** A native settings row, as in Discord's own settings: a `UiKit_Settings_Item_Icon` label. */
    private fun row(title: String, icon: String, action: () -> Unit): TextView {
        val context = requireContext()
        val view =
            TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon).apply {
                text = title
                val attribute = TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attribute, true) &&
                    attribute.resourceId != 0
                ) {
                    background = context.getDrawable(attribute.resourceId)
                }
                val res = Utils.getResId(icon, "drawable")
                if (res != 0) {
                    val tint = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
                    setCompoundDrawablesRelativeWithIntrinsicBounds(
                        DrawableCompat.getDrawable(context, res, tint),
                        null,
                        null,
                        null,
                    )
                }
                isClickable = true
                setOnClickListener { action() }
            }
        content.addView(view, LinearLayout.LayoutParams(-1, -2))
        return view
    }

    private companion object {
        const val OPEN_TAB = "settingsOpenTab"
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
    }
}
