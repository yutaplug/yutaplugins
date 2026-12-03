package com.github.yutaplug.fixes.activities

import android.os.Bundle
import android.view.View
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.FixOption
import com.lytefast.flexinput.R

/**
 * Opened by holding an Activities button: switches to hide the chat box's or the calls' buttons, the same options as
 * on the fix's options page, applied at once.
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
            android.widget.TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply {
                text = "Activities buttons"
                setPaddingRelative(paddingStart, paddingTop, paddingEnd, 0)
            },
        )
        for (option in listOf(owner.chatHidden, owner.callHidden, owner.pickerHidden)) addView(toggle(owner, option))
        addView(
            android.widget.TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
                text = "They can be shown again in Fixes' settings, under Activities."
                background = null
            },
        )
    }

    private fun toggle(owner: ActivitiesFix, option: FixOption): CheckedSetting {
        val row = Utils.createCheckedSetting(requireContext(), CheckedSetting.ViewType.SWITCH, option.title, option.description)
        row.isChecked = owner.isOptionOn(option)
        row.setOnCheckedListener { on -> owner.setOption(option, on) }
        return row
    }
}
