package com.github.yutaplug.fixes

import android.graphics.Color
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SelectDialog
import com.aliucord.fragments.SettingsPage
import com.discord.utilities.drawable.DrawableCompat
import com.discord.views.CheckedSetting
import com.discord.views.segmentedcontrol.CardSegment
import com.discord.views.segmentedcontrol.SegmentedControlContainer
import com.github.yutaplug.fixes.markdown.ModernMarkdown
import com.github.yutaplug.fixes.markdown.MarkdownPage
import com.github.yutaplug.fixes.logs.AppLog
import com.github.yutaplug.fixes.updater.UpdaterFix
import com.github.yutaplug.fixes.voice.VoiceChanger
import com.github.yutaplug.fixes.voice.VoiceChangerPage
import com.github.yutaplug.fixes.voice.VoiceFix
import com.lytefast.flexinput.R

/** The plugin settings: a tab per [Category], each with its explanation and its fixes' switches, then Logs. */
class FixesSettings(private val plugin: Fixes) : SettingsPage() {
    /** Where the open tab's content goes, below the tabs. */
    private lateinit var content: LinearLayout

    /** The warning about enabled plugins that Fixes replaces, between the tabs and [content]. */
    private lateinit var warning: LinearLayout

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle("Fixes")
        setActionBarSubtitle("Plugin settings")
        val context = requireContext()
        linearLayout.setPadding(0, 0, 0, ThemeUi.dp(context, 16))
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))

        val categories = Category.values()
        // A tab per category, then Logs.
        val titles = categories.map { it.title } + LOGS_TITLE
        val saved = plugin.settings.getInt(OPEN_TAB, 0)
        val tabs = tabs(titles)
        // Without the tabs only the first category can be shown.
        val open = if (tabs != null && saved >= 0 && saved < titles.size) saved else 0
        tabs?.let {
            it.setOnSegmentSelectedChangeListener { index ->
                it.setSelectedIndex(index)
                plugin.settings.setInt(OPEN_TAB, index)
                showTab(index)
            }
            it.a(open)
            addView(it)
        }
        warning = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(warning)
        showConflictWarning()
        content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(content)
        showTab(open)
    }

    /**
     * A warning card under the tabs while plugins that Fixes replaces are still enabled (until "Don't ask again").
     * Tapping it opens the replacement dialog. It's Discord's own notice card, from its Nitro settings.
     */
    private fun showConflictWarning() {
        warning.removeAllViews()
        if (plugin.conflictWarningHidden) return
        val conflicts = plugin.conflicts()
        if (conflicts.isEmpty()) return
        val context = requireContext()
        try {
            val card = LayoutInflater.from(context)
                .inflate(Utils.getResId("widget_settings_premium_price_change_notice", "layout"), warning, false)
            val text = card.findViewById<TextView>(Utils.getResId("textview", "id"))
            val names = conflicts.map { it.plugin }
            text.text = if (names.size == 1) {
                "The ${names[0]} plugin is still enabled, so the Fixes option replacing it stays off. " +
                    "Tap to disable or uninstall it."
            } else {
                "The ${names(names)} plugins are still enabled, so the Fixes options replacing them stay off. " +
                    "Tap to disable or uninstall them."
            }
            val icon = Utils.getResId("ic_warning_circle_24dp", "drawable")
            if (icon != 0) {
                val yellow = ContextCompat.getColor(context, Utils.getResId("status_yellow", "color"))
                text.setCompoundDrawablesRelativeWithIntrinsicBounds(DrawableCompat.getDrawable(context, icon, yellow), null, null, null)
            }
            val ripple = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0) {
                text.background = context.getDrawable(ripple.resourceId)
            }
            text.isClickable = true
            text.setOnClickListener {
                val choices = plugin.conflicts()
                if (choices.isEmpty()) {
                    showConflictWarning()
                    return@setOnClickListener
                }
                ReplacePluginsDialog.show(parentFragmentManager, choices) { answer ->
                    plugin.answerReplace(answer, choices)
                    if (!isAdded) return@show
                    showConflictWarning()
                    // Redrawn, since the replaced plugins' notes under the switches may be gone.
                    val tab = plugin.settings.getInt(OPEN_TAB, 0)
                    if (tab >= 0 && tab < Category.values().size) showTab(tab)
                }
            }
            (card.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = ThemeUi.dp(context, 8)
            warning.addView(card)
        } catch (error: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not show the replaced plugins warning", error)
        }
    }

    private fun showTab(index: Int) {
        val categories = Category.values()
        if (index < categories.size) showCategory(categories[index]) else showLogs()
    }

    /**
     * Discord's own tabs (a segmented control), taken from the emoji picker. It has three; more are the picker's
     * last tab taken from another copy, so they look the same. Null if Discord's layout couldn't be used.
     */
    private fun tabs(titles: List<String>): SegmentedControlContainer? =
        try {
            val discordIds = listOf("expression_tray_emoji_card", "expression_tray_gif_card", "expression_tray_sticker_card")
                .map { Utils.getResId(it, "id") }
            val tabs = trayTabs()
            // Other plugins add their own tabs to the emoji picker (like a Media one), which would show up here too
            // and do nothing: keep only Discord's own.
            var c = tabs.childCount - 1
            while (c >= 0) {
                val child = tabs.getChildAt(c)
                if (child !is CardSegment || !discordIds.contains(child.id)) tabs.removeViewAt(c)
                c--
            }
            while (tabs.childCount < titles.size) {
                val extra = trayTabs()
                val segment = extra.findViewById<View>(discordIds[2]) ?: extra.getChildAt(extra.childCount - 1)
                extra.removeView(segment)
                tabs.addView(segment)
            }
            while (tabs.childCount > titles.size) tabs.removeViewAt(tabs.childCount - 1)
            val ours = ArrayList<View>()
            var i = 0
            while (i < tabs.childCount) {
                val segment = tabs.getChildAt(i) as CardSegment
                segment.setText(titles[i])
                segment.contentDescription = titles[i]
                fitOnOneLine(segment)
                ours.add(segment)
                i++
            }
            // And any added later, once it's on screen.
            tabs.setOnHierarchyChangeListener(
                object : ViewGroup.OnHierarchyChangeListener {
                    override fun onChildViewAdded(parent: View, child: View) {
                        if (!ours.contains(child)) parent.post { (parent as ViewGroup).removeView(child) }
                    }

                    override fun onChildViewRemoved(parent: View, child: View) {}
                },
            )
            tabs
        } catch (e: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not make the category tabs", e)
            null
        }

    /**
     * Keeps a tab's title on one line: Discord's segment wraps its text, so on narrow screens or with a large font
     * "Backports" broke in two. The text fills the segment (evenly padded) and shrinks to fit when it must.
     */
    private fun fitOnOneLine(segment: CardSegment) {
        val text = segment.findViewById<TextView>(Utils.getResId("card_segment_text", "id")) ?: return
        val row = text.parent as? LinearLayout ?: return
        val side = ThemeUi.dp(segment.context, 4)
        row.setPaddingRelative(side, row.paddingTop, side, row.paddingBottom)
        row.layoutParams = row.layoutParams?.apply { width = ViewGroup.LayoutParams.MATCH_PARENT }
        text.setPaddingRelative(0, text.paddingTop, 0, text.paddingBottom)
        text.layoutParams = (text.layoutParams as LinearLayout.LayoutParams).apply {
            width = 0
            weight = 1f
        }
        text.gravity = android.view.Gravity.CENTER
        text.maxLines = 1
        text.ellipsize = null
        val largest = text.textSize.toInt()
        val smallest = Math.min(largest, ThemeUi.dp(segment.context, 9))
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            text,
            smallest,
            Math.max(largest, smallest + 1),
            1,
            TypedValue.COMPLEX_UNIT_PX,
        )
    }

    /** The emoji picker's segmented control, out of its layout. */
    private fun trayTabs(): SegmentedControlContainer {
        val tray = LayoutInflater.from(requireContext())
            .inflate(Utils.getResId("widget_expression_tray", "layout"), null, false)
        val tabs = tray.findViewById<SegmentedControlContainer>(Utils.getResId("expression_tray_segmented_control", "id"))
        (tabs.parent as ViewGroup).removeView(tabs)
        return tabs
    }

    /** The Logs tab: the app's log, to share or save. */
    private fun showLogs() {
        content.removeAllViews()
        subtext(
            "The app's log: what Fixes, your other plugins and Discord write while it runs, including just before " +
                "a crash. It starts with your phone and Android version, the app's and Fixes' versions, which fixes " +
                "are on, and your plugins. Send it when something doesn't work.",
        )
        row("Share log", "ic_share_24dp") {
            // The screen this page is in, taken now: the share sheet is opened from it once the log is ready.
            val screen = requireActivity()
            withLog({ text -> AppLog.shareIntent(screen, text) }) { intent ->
                logsLogger.info("Opening the share sheet")
                screen.startActivity(intent)
            }
        }
        row("Save log to Downloads", "ic_file_download_white_24dp") {
            val context = requireContext().applicationContext
            withLog({ text -> AppLog.save(context, text) }) { name -> Utils.showToast("Saved to Downloads/$name", true) }
        }
    }

    /**
     * Collects the log and runs [background] with it off the main thread, then [then] with its result on the main
     * thread. Failures are logged and shown.
     */
    private fun <T> withLog(background: (String) -> T, then: (T) -> Unit) {
        val context = requireContext().applicationContext
        Utils.showToast("Collecting the log...")
        Utils.threadPool.execute {
            var result: T? = null
            var failed: Throwable? = null
            try {
                result = background(AppLog.collect(context, plugin))
            } catch (e: Throwable) {
                failed = e
            }
            Utils.mainThread.post {
                try {
                    failed?.let { throw it }
                    @Suppress("UNCHECKED_CAST")
                    then(result as T)
                } catch (e: Throwable) {
                    logsLogger.error("Could not share or save the log", e)
                    Utils.showToast("Could not get the log: ${e.message ?: e.javaClass.simpleName}", true)
                }
            }
        }
    }

    private val logsLogger = com.aliucord.Logger("Fixes/Logs")

    private fun showCategory(category: Category) {
        content.removeAllViews()
        subtext(category.explanation)
        for (fix in plugin.fixes.filter { it.category == category }.sortedBy { it.title.lowercase() }) addFix(fix)
        if (category == Category.BACKPORTS) subtext("More backports coming soon...")
    }

    private fun addFix(fix: Fix) {
        val context = requireContext()
        val replaced = plugin.enabledReplaced(fix)
        val subtext = buildString {
            fix.disabledReason?.let { append("⚠ ").append(it).append("\n\n") }
            fix.warning?.let { append("⚠ ").append(it).append("\n\n") }
            append(fix.description)
            if (replaced.isNotEmpty()) {
                append("\n\nReplaces the ").append(names(replaced)).append(" plugin you have enabled. Turning this on disables it.")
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
                    if (checked && replaced.isNotEmpty()) showCategory(fix.category)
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
                        showCategory(fix.category)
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
            parts.add("This disables the ${names(replaced)} plugin, since ${fix.title} replaces it.")
        }
        return if (parts.isEmpty()) null else parts.joinToString("\n\n")
    }

    private fun names(plugins: List<String>): String = plugins.joinToString(" and ")

    /** A fix's own rows under its switch: its options and tools. */
    private fun addExtraRows(fix: Fix) {
        if (fix.fixOptions.isNotEmpty()) {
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
    }
}
