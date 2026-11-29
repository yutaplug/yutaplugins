package com.github.yutaplug.fixes

import android.graphics.Color
import android.view.View
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.views.CheckedSetting

/** A fix's [Fix.fixOptions], as Discord's own settings switches. */
internal class FixOptionsPage(private val plugin: Fixes, private val fix: Fix) : SettingsPage() {
    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle(fix.title)
        setActionBarSubtitle("Fixes")
        val context = requireContext()
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))

        for (option in fix.fixOptions) {
            addView(
                Utils.createCheckedSetting(context, CheckedSetting.ViewType.SWITCH, option.title, option.description).apply {
                    isChecked = fix.isOptionOn(option)
                    setOnCheckedListener { checked ->
                        plugin.settings.setBool(option.key, checked)
                        if (fix.started) fix.onOptionChanged(option)
                    }
                },
            )
        }
    }
}
