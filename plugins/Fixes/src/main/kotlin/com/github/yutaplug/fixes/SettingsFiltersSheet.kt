package com.github.yutaplug.fixes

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
 * What the filter button in the Fixes settings' header opens: which options are listed, and how the page behaves.
 * Changes apply to the page at once.
 */
internal class SettingsFiltersSheet(private val page: FixesSettings? = null) : BottomSheet() {
    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val owner = page
        if (owner == null) {
            // Android brought the sheet back without its page (after the app was closed in the background).
            dismiss()
            return
        }
        addView(
            TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_Header).apply {
                text = "Settings page"
                setPaddingRelative(paddingStart, paddingTop, paddingEnd, 0)
            },
        )
        addShowRow(owner)
        addSwitch("Newest first", "The options added last are at the top, instead of sorting by name.", owner.newestFirst) {
            owner.newestFirst = it
        }
        addSwitch("Hide the category bar while searching", "More room for what the search finds in every category.", owner.hidesTabs) {
            owner.hidesTabs = it
        }
        addSwitch("Remember scroll position", "Each category opens where you left it instead of at its top, until you close the settings.", owner.remembersScroll) {
            owner.remembersScroll = it
        }
        addSwitch("Uninstall replaced plugins", "Instead of disabling them when you turn on an option.", owner.uninstallsReplaced) {
            owner.uninstallsReplaced = it
        }
        accountRow("Get replaced plugins back", "").first.setOnClickListener {
            dismiss()
            owner.openReplacedPlugins()
        }
        addAskAgainRow(owner)
    }

    private fun addSwitch(title: String, description: String, on: Boolean, changed: (Boolean) -> Unit) {
        val row = Utils.createCheckedSetting(requireContext(), CheckedSetting.ViewType.SWITCH, title, description)
        row.isChecked = on
        row.setOnCheckedListener { changed(it) }
        addView(row)
    }

    /** All, Enabled or Disabled, in a row of Discord's Account settings with the picked one at its end. */
    private fun addShowRow(owner: FixesSettings) {
        val (row, picked) = accountRow("Show", owner.shownLabel)
        row.setOnClickListener { owner.pickShown { picked.text = owner.shownLabel } }
    }

    /** Forgets every "Don't ask again". Its end says whether there's any. */
    private fun addAskAgainRow(owner: FixesSettings) {
        val (row, state) = accountRow("\"Don't ask again\" answers", if (owner.hasSilencedQuestions) "Reset" else NONE_SAVED)
        row.setOnClickListener {
            if (!owner.hasSilencedQuestions) {
                Utils.showToast("No question was answered with \"Don't ask again\"")
                return@setOnClickListener
            }
            owner.askAgain()
            state.text = NONE_SAVED
            Utils.showToast("Reset, Fixes can ask again the next time Aliucord starts")
        }
    }

    /** Adds a row of Discord's Account settings: [label], and [value] at its end. Returns it with the value's text. */
    private fun accountRow(label: String, value: String): Pair<View, TextView> {
        val account = LayoutInflater.from(requireContext())
            .inflate(Utils.getResId("widget_settings_account", "layout"), null, false)
        val row = account.findViewById<ViewGroup>(Utils.getResId("settings_account_tag_container", "id"))
        (row.parent as ViewGroup).removeView(row)
        row.findViewById<TextView>(Utils.getResId("settings_account_tag_label", "id")).text = label
        val picked = row.findViewById<TextView>(Utils.getResId("settings_account_tag_text", "id"))
        picked.text = value
        addView(row)
        return row to picked
    }

    private companion object {
        const val NONE_SAVED = "None saved"
    }
}
