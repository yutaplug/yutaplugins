package com.github.yutaplug.fixes

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SettingsPage
import com.aliucord.fragments.SelectDialog
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.lytefast.flexinput.R

/**
 * A fix's options page: its [Fix.fixOptions] as Discord's own settings switches, its [Fix.fixChoices] as rows of
 * Discord's Account settings (a label and the current value, picked from a list), and its [Fix.fixActions].
 */
internal class FixOptionsPage(private val plugin: Fixes, private val fix: Fix) : SettingsPage() {
    /** Each value row, with how to read what it shows. */
    private val values = ArrayList<Pair<TextView, () -> String>>()

    /** The fix's [Fix.optionsPreview], redrawn after each change. */
    private var preview: View? = null

    private fun refreshPreview() {
        preview?.let { fix.refreshOptionsPreview(it) }
    }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle(fix.title)
        setActionBarSubtitle("Fixes")
        values.clear()
        fix.optionsPage = java.lang.ref.WeakReference(this)
        val context = linearLayout.context
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        preview = fix.optionsPreview(context)?.also { addView(it) }

        for (option in fix.fixOptions) {
            addView(
                Utils.createCheckedSetting(context, CheckedSetting.ViewType.SWITCH, option.title, option.description).apply {
                    isChecked = fix.isOptionOn(option)
                    if (fix.onlyOptions) {
                        toggleOnly(this, option)
                        return@apply
                    }
                    setOnCheckedListener { checked ->
                        plugin.settings.setBool(option.key, checked)
                        if (fix.started) fix.onOptionChanged(option)
                        refreshPreview()
                        plugin.refreshOptionRows()
                    }
                },
            )
        }

        for (choice in fix.fixChoices) {
            val value = valueRow(choice.title) { shown -> pick(choice, shown) }
            value.text = choice.labelOf(fix.choiceOf(choice))
            values.add(Pair(value) { choice.labelOf(fix.choiceOf(choice)) })
            subtext(choice.description)
        }

        for (action in fix.fixActions) {
            val value = valueRow(action.title) { action.run(linearLayout.context) }
            val shows = action.shows
            value.text = shows?.invoke() ?: ""
            if (shows != null) values.add(Pair(value, shows))
            subtext(action.description)
        }
    }

    /** An option of a fix without a switch of its own: the first one turned on may have a plugin to replace. */
    private fun toggleOnly(switch: CheckedSetting, option: FixOption) {
        var reverting = false
        switch.setOnCheckedListener { checked ->
            if (reverting) return@setOnCheckedListener
            // A shared option belongs to another fix, with plugins of its own to replace.
            val owner = plugin.ownerOf(option) ?: fix
            val replaced = if (checked) plugin.enabledReplaced(owner) else emptyList()
            if (replaced.isEmpty()) {
                plugin.setOnlyOption(fix, option, checked)
                return@setOnCheckedListener
            }
            // Stays off until it's confirmed.
            reverting = true
            switch.isChecked = false
            reverting = false
            val manager = ChannelListParts.activityOf(linearLayout.context)?.supportFragmentManager ?: return@setOnCheckedListener
            val dialog = ConfirmDialog()
            dialog
                .setTitle("Turn on ${owner.title}?")
                .setDescription(
                    "This ${if (plugin.uninstallReplaced) "uninstalls" else "disables"} the ${FixRows.names(replaced)} plugin, " +
                        "since ${owner.title} replaces it.",
                )
                .setOnOkListener {
                    dialog.dismiss()
                    plugin.setOnlyOption(fix, option, true)
                    reverting = true
                    switch.isChecked = true
                    reverting = false
                }.show(manager, "FixConfirm")
        }
    }

    override fun onDestroyView() {
        if (fix.optionsPage?.get() === this) fix.optionsPage = null
        super.onDestroyView()
    }

    /** Shows each row's current value again, after it changed outside this page. */
    fun refreshValues() {
        for ((view, read) in values) view.text = read()
    }

    /** Discord's SelectDialog with [choice]'s entries; the pick is saved and shown at once. */
    private fun pick(choice: FixChoice, shown: TextView) {
        // The page is run by Aliucord's proxy, so its own fragment manager isn't set: dialogs go on the activity.
        val manager = ChannelListParts.activityOf(linearLayout.context)?.supportFragmentManager ?: return
        SelectDialog().apply {
            title = choice.title
            items = choice.choices.map { it.first }.toTypedArray()
            onResultListener = { which ->
                val value = choice.choices[which].second
                if (fix.canChoose(choice, value, linearLayout.context)) {
                    plugin.settings.setString(choice.key, value)
                    shown.text = choice.choices[which].first
                    if (fix.started) fix.onChoiceChanged(choice)
                    refreshPreview()
                }
            }
        }.show(manager, "FixesChoice")
    }

    /** A row from Discord's Account settings: [title] on the left, a value and an arrow on the right. */
    private fun valueRow(title: String, onClick: (TextView) -> Unit): TextView {
        val account = LayoutInflater.from(linearLayout.context)
            .inflate(Utils.getResId("widget_settings_account", "layout"), linearLayout, false)
        val row = account.findViewById<ViewGroup>(Utils.getResId("settings_account_tag_container", "id"))
        (row.parent as ViewGroup).removeView(row)
        row.findViewById<TextView>(Utils.getResId("settings_account_tag_label", "id")).text = title
        val value = row.findViewById<TextView>(Utils.getResId("settings_account_tag_text", "id"))
        row.setOnClickListener { onClick(value) }
        addView(row)
        return value
    }

    private fun subtext(text: String) {
        addView(TextView(linearLayout.context, null, 0, R.i.UiKit_Settings_Item_SubText).apply { this.text = text })
    }
}
