package com.github.yutaplug.fixes.pluginbrowser

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.views.CheckedSetting
import com.lytefast.flexinput.R

/**
 * The plugin browser's filters, opened from the filter button in its header: Show, Developer and Sort by (Discord's
 * Account settings rows, each opening a list), the switch that hides plugins Fixes replaces, and a way back to every
 * plugin. Changes apply to the list at once.
 */
internal class PluginFiltersSheet(private val page: PluginBrowserPage? = null) : BottomSheet() {
    private val values = ArrayList<Pair<TextView, () -> String>>()
    private var reset: View? = null

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val owner = page
        if (owner == null) {
            // Android brought the sheet back without its page (after the app was closed in the background).
            dismiss()
            return
        }
        val context = requireContext()
        addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply {
                text = "Filters"
                setPaddingRelative(paddingStart, paddingTop, paddingEnd, 0)
            },
        )
        choiceRow("Show", { owner.statusLabel() }) { owner.pickStatus(::refresh) }
        choiceRow("Developer", { owner.developerLabel() }) { owner.pickDeveloper(::refresh) }
        choiceRow("Sort by", { owner.orderLabel() }) { owner.pickOrder(::refresh) }
        addView(
            Utils.createCheckedSetting(
                context,
                CheckedSetting.ViewType.SWITCH,
                "Hide plugins Fixes replaces",
                "Plugins whose features a fix that's on already has.",
            ).apply {
                isChecked = owner.hidesReplacedPlugins
                setOnCheckedListener { checked -> owner.hidesReplacedPlugins = checked }
            },
        )
        val clear = TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon).apply {
            text = "Show all plugins"
            val ripple = android.util.TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0) {
                background = context.getDrawable(ripple.resourceId)
            }
            isClickable = true
            setOnClickListener {
                owner.resetFilters()
                refresh()
            }
        }
        reset = clear
        addView(clear)
        refresh()
    }

    override fun onDestroyView() {
        values.clear()
        reset = null
        super.onDestroyView()
    }

    /** A row of Discord's Account settings: [title] on the left, its current value and an arrow on the right. */
    private fun choiceRow(title: String, value: () -> String, onClick: () -> Unit) {
        val account = LayoutInflater.from(requireContext())
            .inflate(Utils.getResId("widget_settings_account", "layout"), null, false)
        val row = account.findViewById<ViewGroup>(Utils.getResId("settings_account_tag_container", "id"))
        (row.parent as ViewGroup).removeView(row)
        row.findViewById<TextView>(Utils.getResId("settings_account_tag_label", "id")).text = title
        val shown = row.findViewById<TextView>(Utils.getResId("settings_account_tag_text", "id"))
        row.setOnClickListener { onClick() }
        values.add(shown to value)
        addView(row)
    }

    /** Shows the current values again, and the reset row only while some filter hides plugins. */
    private fun refresh() {
        val owner = page ?: return
        for ((shown, value) in values) shown.text = value()
        reset?.visibility = if (owner.hasActiveFilters()) View.VISIBLE else View.GONE
    }
}
