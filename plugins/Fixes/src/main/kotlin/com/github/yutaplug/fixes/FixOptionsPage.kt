package com.github.yutaplug.fixes

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SettingsPage
import com.aliucord.fragments.SelectDialog
import com.discord.views.CheckedSetting
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.lytefast.flexinput.R

/**
 * A fix's options page: its [Fix.fixOptions] as Discord's own settings switches, its [Fix.fixChoices] as rows of
 * Discord's Account settings (a label and the current value, picked from a list), and its [Fix.fixActions].
 */
internal class FixOptionsPage(private val plugin: Fixes, private val fix: Fix) : SettingsPage() {
    /** Each value row, with how to read what it shows. */
    private val values = ArrayList<Pair<TextView, () -> String>>()

    /** Each row's picture ([FixAction.picture]), with how to draw it. */
    private val pictures = ArrayList<Pair<SimpleDraweeView, (SimpleDraweeView) -> Unit>>()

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
        pictures.clear()
        fix.optionsPage = java.lang.ref.WeakReference(this)
        val context = linearLayout.context
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        preview = fix.optionsPreview(context)?.also { addView(it) }

        val switches = OptionSwitches(context, fix) { row, option, all ->
            if (fix.onlyOptions) {
                toggleOnly(row, option)
            } else {
                row.setOnCheckedListener { checked ->
                    plugin.settings.setBool(option.key, checked)
                    val owner = plugin.ownerOf(option) ?: fix
                    if (owner.started) owner.onOptionChanged(option)
                    refreshPreview()
                    plugin.refreshOptionRows()
                    all.refresh()
                }
            }
        }
        for (option in fix.fixOptions) {
            option.header?.let { header(it) }
            onCard { place ->
                place.addView(switches.add(option))
                for (action in fix.fixActions) if (action.under === option) addAction(place, action)
            }
        }

        for (choice in fix.fixChoices) {
            choice.header?.let { header(it) }
            onCard { place ->
                val value = valueRow(place, choice.title) { shown -> pick(choice, shown) }
                value.text = choice.labelOf(fix.choiceOf(choice))
                values.add(Pair(value) { choice.labelOf(fix.choiceOf(choice)) })
                subtext(place, choice.description)
            }
        }

        for (action in fix.fixActions) if (action.under == null) onCard { addAction(it, action) }
    }

    /** Each option is on a card with what belongs to it, while Fixes settings on cards is on. */
    private fun onCard(fill: (LinearLayout) -> Unit) = plugin.settingsCards.card(linearLayout, fill)

    private fun addAction(place: LinearLayout, action: FixAction) {
        val value = valueRow(place, action.title) { action.run(linearLayout.context) }
        val shows = action.shows
        value.text = shows?.invoke() ?: ""
        if (shows != null) values.add(Pair(value, shows))
        action.picture?.let { addPicture(value, it) }
        subtext(place, action.description)
    }

    /** Puts a picture before the arrow of [value]'s row: the label takes the free space instead of the value. */
    private fun addPicture(value: TextView, draw: (SimpleDraweeView) -> Unit) {
        val row = value.parent as LinearLayout
        val label = row.getChildAt(0)
        label.layoutParams = LinearLayout.LayoutParams(0, label.layoutParams.height, 1f)
        value.layoutParams = LinearLayout.LayoutParams(-2, value.layoutParams.height)
        value.setPaddingRelative(ThemeUi.dp(row.context, 8), value.paddingTop, value.paddingEnd, value.paddingBottom)
        val size = ThemeUi.dp(row.context, 24)
        val image = SimpleDraweeView(row.context)
        row.addView(image, 1, LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_VERTICAL })
        pictures.add(Pair(image, draw))
        draw(image)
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
        for ((image, draw) in pictures) draw(image)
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

    private fun valueRow(place: LinearLayout, title: String, onClick: (TextView) -> Unit): TextView {
        val (row, value) = makeValueRow(linearLayout.context, title, onClick)
        place.addView(row)
        return value
    }

    private fun header(title: String) =
        addView(TextView(linearLayout.context, null, 0, R.i.UiKit_Settings_Item_Header).apply { text = title })

    private fun subtext(place: LinearLayout, text: String) = place.addView(makeSubtext(linearLayout.context, text))

    companion object {
        /** Discord's switch row for [option], greyed out and off while it does nothing ([Fix.blockedReason]). */
        fun makeSwitch(context: Context, fix: Fix, option: FixOption): CheckedSetting {
            val blocked = fix.blockedReason(option)
            val text = if (blocked == null) option.description else "⚠ $blocked\n\n${option.description}"
            val row = Utils.createCheckedSetting(context, CheckedSetting.ViewType.SWITCH, option.title, text)
            row.isChecked = blocked == null && fix.isOptionOn(option)
            // Discord's own disabled switch: a tap shows the reason.
            if (blocked != null) row.c(blocked)
            return row
        }

        /** A row from Discord's Account settings: [title] on the left, a value (returned too) and an arrow on the right. */
        fun makeValueRow(context: Context, title: String, onClick: (TextView) -> Unit): Pair<View, TextView> {
            val account = LayoutInflater.from(context).inflate(Utils.getResId("widget_settings_account", "layout"), null)
            val row = account.findViewById<ViewGroup>(Utils.getResId("settings_account_tag_container", "id"))
            (row.parent as ViewGroup).removeView(row)
            row.findViewById<TextView>(Utils.getResId("settings_account_tag_label", "id")).text = title
            val value = row.findViewById<TextView>(Utils.getResId("settings_account_tag_text", "id"))
            row.setOnClickListener { onClick(value) }
            return row to value
        }

        /** A description under such a row. */
        fun makeSubtext(context: Context, text: String): TextView =
            TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply { this.text = text }
    }
}
