package com.github.yutaplug.fixes

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.views.Divider
import com.discord.utilities.drawable.DrawableCompat
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.markdown.MarkdownPage
import com.github.yutaplug.fixes.markdown.ModernMarkdown
import com.github.yutaplug.fixes.messagemenu.MessageMenuFix
import com.github.yutaplug.fixes.messagemenu.MessageMenuPage
import com.github.yutaplug.fixes.searchfilters.FilterOrderPage
import com.github.yutaplug.fixes.searchfilters.SearchFiltersFix
import com.github.yutaplug.fixes.updater.UpdaterFix
import com.github.yutaplug.fixes.voice.VoiceChanger
import com.github.yutaplug.fixes.voice.VoiceChangerSheet
import com.github.yutaplug.fixes.voice.VoiceFix
import com.lytefast.flexinput.R

/**
 * Makes a fix's rows (its switch, then its options and tools) into [target], the same on the settings page's tabs and
 * on a group's page ([FixGroupPage]). [fragments] gives the manager for the confirmation dialogs, and [changed] runs
 * after a change that can change what the rows say (a replaced plugin turned off).
 */
internal class FixRows(
    private val plugin: Fixes,
    var target: LinearLayout,
    private val fragments: () -> FragmentManager?,
    private val changed: () -> Unit,
) {
    private val context: Context get() = target.context

    fun addFix(fix: Fix) {
        val replaced = plugin.enabledReplaced(fix)
        val conflicts = plugin.enabledConflicts(fix)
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
            if (conflicts.isNotEmpty()) {
                val them = if (conflicts.size == 1) "plugin is" else "plugins are"
                append("\n\nOff while your ").append(names(conflicts)).append(" $them enabled: they can't run together. ")
                append("Turning this on disables ").append(if (conflicts.size == 1) "it." else "them.")
            }
            if (fix.requiresRestart) append("\n\nTurning this on or off needs a restart.")
        }
        if (fix.onlyOptions) {
            fix.addOptionRow(linkRow(fix.title) { Utils.openPageWithProxy(context, FixOptionsPage(plugin, fix)) })
            subtext(subtext)
            target.addView(Divider(context))
            return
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
                if (reverting || fix.syncingSwitches) return@setOnCheckedListener
                val confirm = confirmation(fix, replaced, conflicts)
                if (!checked || confirm == null) {
                    plugin.setFixEnabled(fix, checked, disableConflicts = true)
                    if (checked && (replaced.isNotEmpty() || conflicts.isNotEmpty())) changed()
                    return@setOnCheckedListener
                }
                // Stays off until it's confirmed.
                reverting = true
                switch.isChecked = false
                reverting = false
                val manager = fragments() ?: return@setOnCheckedListener
                val dialog = ConfirmDialog()
                dialog
                    .setTitle("Turn on ${fix.title}?")
                    .setDescription(confirm)
                    .setIsDangerous(fix.warning != null || conflicts.isNotEmpty())
                    .setOnOkListener {
                        dialog.dismiss()
                        plugin.setFixEnabled(fix, true, disableConflicts = true)
                        // Redrawn, since the plugin it replaced is now off (and the note about it is gone).
                        changed()
                    }.show(manager, "FixConfirm")
            }
        }
        if (reason == null) fix.addSwitch(switch)
        target.addView(switch)
        addExtraRows(fix)
    }

    /** What has to be confirmed before turning [fix] on, or null. */
    private fun confirmation(fix: Fix, replaced: List<String>, conflicts: List<String>): String? {
        val parts = ArrayList<String>()
        fix.warning?.let { parts.add(it) }
        if (replaced.isNotEmpty()) {
            parts.add("This ${if (plugin.uninstallReplaced) "uninstalls" else "disables"} the ${names(replaced)} plugin, since ${fix.title} replaces it.")
        }
        if (conflicts.isNotEmpty()) {
            val them = if (conflicts.size == 1) "plugin, since it can't" else "plugins, since they can't"
            parts.add("This disables the ${names(conflicts)} $them run with ${fix.title}. Turning one back on in the Plugins page turns ${fix.title} off again.")
        }
        return if (parts.isEmpty()) null else parts.joinToString("\n\n")
    }

    /** A fix's own rows under its switch: its options and tools. */
    private fun addExtraRows(fix: Fix) {
        if (fix.hasOptionsPage) {
            row("${fix.title} options", "ic_settings_grey_a60_24dp") {
                Utils.openPageWithProxy(context, FixOptionsPage(plugin, fix))
            }
        }
        when (fix) {
            is ModernMarkdown -> row("Markdown appearance", "ic_theme_24dp") {
                Utils.openPageWithProxy(context, MarkdownPage(plugin.settings, plugin.markdown))
            }
            is MessageMenuFix -> row("Choose and sort the options", "ic_edit_24dp") {
                Utils.openPageWithProxy(context, MessageMenuPage(fix.layout))
            }
            is SearchFiltersFix -> row("Sort the filters", "ic_sort_grey_24dp") {
                Utils.openPageWithProxy(context, FilterOrderPage(fix.order))
            }
            is UpdaterFix -> row("Open updater", "ic_file_download_white_24dp") { UpdaterFix.openUpdater(context) }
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

    /** [VoiceChanger]'s sheet; the row shows the effect picked there. */
    private fun pickVoiceChanger(label: TextView) {
        val manager = ChannelListParts.activityOf(context)?.supportFragmentManager ?: return
        VoiceChangerSheet.show(manager, plugin.settings, plugin.resources) { label.text = voiceChangerTitle() }
    }

    /**
     * A group's row: a row of Discord's Account settings (its name, how many of its fixes are on, and an arrow),
     * opening the group's page, then the group's description under it.
     */
    fun addGroup(group: FixGroup, fixes: List<Fix>) {
        var on = 0
        for (fix in fixes) if (fix.disabledReason == null && plugin.isFixActive(fix)) on++
        linkRow(group.title) { Utils.openPageWithProxy(context, FixGroupPage(plugin, group)) }.text = "$on of ${fixes.size} on"
        subtext("${group.description} Search finds these too.")
        target.addView(Divider(context))
    }

    /** A row of Discord's Account settings: [title], a value (returned, to fill in) and an arrow. */
    private fun linkRow(title: String, action: () -> Unit): TextView {
        val account = LayoutInflater.from(context).inflate(Utils.getResId("widget_settings_account", "layout"), target, false)
        val row = account.findViewById<ViewGroup>(Utils.getResId("settings_account_tag_container", "id"))
        (row.parent as ViewGroup).removeView(row)
        row.findViewById<TextView>(Utils.getResId("settings_account_tag_label", "id")).text = title
        row.setOnClickListener { action() }
        target.addView(row)
        return row.findViewById(Utils.getResId("settings_account_tag_text", "id"))
    }

    /** Text in the style of Discord's settings descriptions. */
    fun subtext(text: CharSequence) {
        target.addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply { this.text = text },
            LinearLayout.LayoutParams(-1, -2),
        )
    }

    /** A native settings row, as in Discord's own settings: a `UiKit_Settings_Item_Icon` label. */
    fun row(title: String, icon: String, action: () -> Unit): TextView {
        val context = context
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
        target.addView(view, LinearLayout.LayoutParams(-1, -2))
        return view
    }

    companion object {
        /** "A", "A and B", or "A, B and C": commas between plugin names, "and" only before the last. */
        fun names(plugins: List<String>): String =
            if (plugins.size < 2) plugins.joinToString("") else plugins.dropLast(1).joinToString(", ") + " and " + plugins.last()
    }
}
