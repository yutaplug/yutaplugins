package com.github.yutaplug.fixes.voice

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.Hook
import com.discord.widgets.voice.sheet.WidgetVoiceSettingsBottomSheet
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixPatcher

/**
 * Part of [VoiceFix]: options that matter during a call, in the sheet behind the call screen's ⋮ button, after its own
 * switches and as copies of one of them. They're always there, so they can be found before they matter. [changed] runs
 * after one is tapped.
 */
internal class CallMenuSwitches(
    private val patcher: FixPatcher,
    private val settings: SettingsAPI,
    private val options: List<FixOption>,
    private val changed: (FixOption) -> Unit,
) {
    fun start() {
        patcher.patch(
            WidgetVoiceSettingsBottomSheet::class.java
                .getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call -> add(call.args[0] as View) },
        )
    }

    private fun add(sheet: View) {
        val id = Utils.getResId("voice_settings_noise_suppression", "id")
        val above = sheet.findViewById<View>(id) ?: return
        val list = above.parent as ViewGroup
        var place = list.indexOfChild(above)
        for (option in options) {
            val spare = LayoutInflater.from(list.context)
                .inflate(Utils.getResId("widget_voice_settings_bottom_sheet", "layout"), list, false)
            val row = spare.findViewById<CompoundButton>(id)
            (row.parent as ViewGroup).removeView(row)
            row.id = View.NO_ID
            row.text = option.title
            row.isChecked = settings.getBool(option.key, option.default)
            row.setOnCheckedChangeListener { _, on ->
                settings.setBool(option.key, on)
                changed(option)
            }
            list.addView(row, ++place)
        }
    }
}
