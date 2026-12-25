package com.github.yutaplug.fixes.activities

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.aliucord.widgets.BottomSheet
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.OptionSwitches
import com.lytefast.flexinput.R

/**
 * Opened by holding an Activities button: the buttons' options (hiding them, where the chat box button goes and their
 * icons), the same as on the fix's options page, applied at once.
 */
internal class ActivityButtonsSheet(private val fix: ActivitiesFix? = null) : BottomSheet() {
    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val owner = fix
        if (owner == null) {
            // Android brought the sheet back without its fix (after the app was closed in the background).
            dismiss()
            return
        }
        val context = requireContext()
        addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply {
                text = "Activities buttons"
                setPaddingRelative(paddingStart, paddingTop, paddingEnd, 0)
            },
        )
        val switches = OptionSwitches(context, owner) { row, option, all ->
            row.setOnCheckedListener { on ->
                owner.setOption(option, on)
                all.refresh()
            }
        }
        for (option in owner.fixOptions) addView(switches.add(option))
        for (choice in owner.fixChoices) addChoice(owner, choice)
        addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
                text = "They can be changed again in Fixes' settings, under Apps and activities."
                background = null
            },
        )
    }

    /** A row from Discord's Account settings (the title, then the value and an arrow) that opens a SelectDialog. */
    private fun addChoice(owner: ActivitiesFix, choice: FixChoice) {
        val account = LayoutInflater.from(requireContext())
            .inflate(Utils.getResId("widget_settings_account", "layout"), null, false)
        val row = account.findViewById<ViewGroup>(Utils.getResId("settings_account_tag_container", "id")) ?: return
        (row.parent as ViewGroup).removeView(row)
        row.findViewById<TextView>(Utils.getResId("settings_account_tag_label", "id"))?.text = choice.title
        val shown = row.findViewById<TextView>(Utils.getResId("settings_account_tag_text", "id"))
        shown?.text = choice.labelOf(owner.choiceOf(choice))
        row.setOnClickListener {
            SelectDialog().apply {
                title = choice.title
                items = choice.choices.map { it.first }.toTypedArray()
                onResultListener = { which ->
                    owner.setChoice(choice, choice.choices[which].second)
                    shown?.text = choice.choices[which].first
                }
            }.show(parentFragmentManager, "FixesActivityIcon")
        }
        addView(row)
    }
}
