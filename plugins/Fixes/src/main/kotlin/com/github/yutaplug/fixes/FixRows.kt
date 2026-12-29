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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.views.Divider
import com.discord.utilities.drawable.DrawableCompat
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.updater.UpdaterFix
import com.lytefast.flexinput.R

/**
 * Makes a fix's rows (its switch, with a cog for its options) into [target], the same on the settings page's tabs and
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

    /** Has [fill] add its rows to a card, or straight to the page while Fixes settings on cards is off. */
    fun onCard(fill: () -> Unit) {
        val page = target
        plugin.settingsCards.card(page) { place ->
            target = place
            try {
                fill()
            } finally {
                target = page
            }
        }
    }

    /** A line under a row, which a card doesn't need. */
    private fun divider() {
        if (!plugin.settingsCards.started) target.addView(Divider(context))
    }

    fun addFix(fix: Fix) = onCard { makeFix(fix) }

    private fun makeFix(fix: Fix) {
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
            divider()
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
                    // This one changes how the page itself looks.
                    if (fix === plugin.settingsCards || (checked && (replaced.isNotEmpty() || conflicts.isNotEmpty()))) changed()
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
        if (fix.hasOptionsPage) addCog(switch, fix)
        // Not one of its options, so it keeps its own row.
        if (fix is UpdaterFix) row("Open updater", "ic_file_download_white_24dp") { UpdaterFix.openUpdater(context) }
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

    /**
     * A cog after [switch] that opens the fix's options, or its only page when that's all there is. The switch row is a
     * RelativeLayout around its container, which makes room for the cog.
     */
    private fun addCog(switch: CheckedSetting, fix: Fix) {
        val container = switch.findViewById<ViewGroup>(Utils.getResId("setting_container", "id")) ?: return
        val side = ThemeUi.dp(context, 16)
        val width = 2 * side + ThemeUi.dp(context, 24)
        container.setPaddingRelative(container.paddingStart, container.paddingTop, width, container.paddingBottom)
        val cog = ImageView(context)
        cog.scaleType = ImageView.ScaleType.CENTER
        val tint = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        cog.setImageDrawable(DrawableCompat.getDrawable(context, Utils.getResId("ic_settings_24dp", "drawable"), tint))
        cog.contentDescription = "${fix.title} options"
        val ripple = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true) && ripple.resourceId != 0) {
            cog.background = context.getDrawable(ripple.resourceId)
        }
        cog.setOnClickListener {
            val page = fix.onlyPage
            if (page != null) page.run(context) else Utils.openPageWithProxy(context, FixOptionsPage(plugin, fix))
        }
        val place = RelativeLayout.LayoutParams(width, ThemeUi.dp(context, 48))
        place.addRule(RelativeLayout.ALIGN_PARENT_END)
        place.addRule(RelativeLayout.CENTER_VERTICAL)
        switch.addView(cog, place)
    }

    /**
     * A group's row: a row of Discord's Account settings (its name, how many of its fixes are on, and an arrow),
     * opening the group's page, then the group's description under it.
     */
    fun addGroup(group: FixGroup, fixes: List<Fix>) {
        var on = 0
        for (fix in fixes) if (fix.disabledReason == null && plugin.isFixActive(fix)) on++
        onCard {
            linkRow(group.title) { Utils.openPageWithProxy(context, FixGroupPage(plugin, group)) }.text = "$on of ${fixes.size} on"
            subtext("${group.explanation} Search finds these too.")
            divider()
        }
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
