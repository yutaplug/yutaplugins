package com.github.yutaplug.fixes

import android.graphics.Color
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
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
import com.github.yutaplug.fixes.screenrefresh.RefreshLog
import com.github.yutaplug.fixes.screenrefresh.ScreenRefreshFix
import com.github.yutaplug.fixes.updater.UpdaterFix
import com.github.yutaplug.fixes.voice.VoiceChanger
import com.github.yutaplug.fixes.voice.VoiceChangerPage
import com.github.yutaplug.fixes.voice.VoiceFix
import com.lytefast.flexinput.R

/** The plugin settings: a tab per [Category], each with its explanation and its fixes' switches. */
class FixesSettings(private val plugin: Fixes) : SettingsPage() {
    /** Where the open tab's content goes, below the tabs. */
    private lateinit var content: LinearLayout

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle("Fixes")
        setActionBarSubtitle("Plugin settings")
        val context = requireContext()
        linearLayout.setPadding(0, 0, 0, ThemeUi.dp(context, 16))
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))

        val categories = Category.values()
        val saved = plugin.settings.getInt(OPEN_TAB, 0)
        val open = if (saved >= 0 && saved < categories.size) saved else 0
        tabs(categories)?.let { tabs ->
            tabs.setOnSegmentSelectedChangeListener { index ->
                tabs.setSelectedIndex(index)
                plugin.settings.setInt(OPEN_TAB, index)
                showCategory(categories[index])
            }
            tabs.a(open)
            addView(tabs)
        }
        content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(content)
        showCategory(categories[open])
    }

    /**
     * Discord's own tabs (a segmented control), taken from the emoji picker, which has exactly three: one per
     * category. Null if Discord's layout couldn't be used, and then only the first category is shown.
     */
    private fun tabs(categories: Array<Category>): SegmentedControlContainer? =
        try {
            val tray = LayoutInflater.from(requireContext())
                .inflate(Utils.getResId("widget_expression_tray", "layout"), null, false)
            val tabs = tray.findViewById<SegmentedControlContainer>(
                Utils.getResId("expression_tray_segmented_control", "id"),
            )
            (tabs.parent as ViewGroup).removeView(tabs)
            var i = 0
            while (i < tabs.childCount && i < categories.size) {
                val segment = tabs.getChildAt(i) as CardSegment
                segment.setText(categories[i].title)
                segment.contentDescription = categories[i].title
                i++
            }
            tabs
        } catch (e: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not make the category tabs", e)
            null
        }

    private fun showCategory(category: Category) {
        content.removeAllViews()
        subtext(category.explanation)
        for (fix in plugin.fixes.filter { it.category == category }.sortedBy { it.title.lowercase() }) addFix(fix)
        if (category == Category.BACKPORTS) subtext("More backports coming soon...")
    }

    private fun addFix(fix: Fix) {
        val context = requireContext()
        val replaced = plugin.installedReplaced(fix)
        val subtext = buildString {
            fix.disabledReason?.let { append("⚠ ").append(it).append("\n\n") }
            fix.warning?.let { append("⚠ ").append(it).append("\n\n") }
            append(fix.description)
            if (replaced.isNotEmpty()) {
                append("\n\nReplaces the ").append(names(replaced)).append(" plugin you have installed. Turning this on uninstalls it.")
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
                        // Redrawn, since the plugin it replaced (and the note about it) is gone.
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
            parts.add("This uninstalls the ${names(replaced)} plugin, since ${fix.title} replaces it.")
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
            is ScreenRefreshFix -> row("Save screen refresh log", "ic_file_download_white_24dp") { saveRefreshLog(fix) }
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

    /** Saves [ScreenRefreshFix]'s diagnostics log to Downloads as a .txt file. */
    private fun saveRefreshLog(fix: ScreenRefreshFix) {
        val context = requireContext().applicationContext
        Utils.threadPool.execute {
            val result = try {
                "Saved to Downloads/" + RefreshLog.saveToDownloads(context, fix.exportText(context))
            } catch (e: Throwable) {
                "Could not save the log: ${e.message ?: e.javaClass.simpleName}"
            }
            Utils.mainThread.post { Utils.showToast(result, true) }
        }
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
    }
}
