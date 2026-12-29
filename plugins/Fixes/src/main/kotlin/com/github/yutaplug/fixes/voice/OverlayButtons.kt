package com.github.yutaplug.fixes.voice

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.fragments.SettingsPage
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi

/** The buttons at the bottom of the voice overlay's menu, in the order they're in. Each can be hidden. */
internal enum class OverlayButton(val title: String, private val viewName: String?, private val tag: String?) {
    SPEAKER("Speaker", "src_toggle", null),
    MUTE("Mute", "mute_toggle", null),
    DEAFEN("Deafen", null, OverlayMenu.DEAFEN),
    SHARE("Share your screen", null, OverlayMenu.SHARE),
    DISCONNECT("Disconnect", "disconnect_btn", null),
    ;

    private val key get() = "voiceOverlayButton_${name.lowercase()}"

    fun isShown(settings: SettingsAPI): Boolean = settings.getBool(key, true)

    fun show(settings: SettingsAPI, shown: Boolean) = settings.setBool(key, shown)

    private fun find(row: ViewGroup): View? =
        if (viewName != null) row.findViewById(ThemeUi.resourceId(viewName, "id")) else row.findViewWithTag(tag)

    companion object {
        /** Hides the buttons turned off in [row], and the card they're on when none is left. */
        fun apply(row: ViewGroup, settings: SettingsAPI) {
            var left = false
            for (button in values()) {
                val view = button.find(row) ?: continue
                if (!button.isShown(settings)) {
                    view.visibility = View.GONE
                } else if (button != SHARE) {
                    // Whether sharing is possible in this call was just checked.
                    view.visibility = View.VISIBLE
                }
                if (view.visibility == View.VISIBLE) left = true
            }
            (row.parent as? View)?.visibility = if (left) View.VISIBLE else View.GONE
        }

        /** "All", or how many of them are shown. */
        fun summary(settings: SettingsAPI): String {
            val shown = values().count { it.isShown(settings) }
            return if (shown == values().size) "All" else "$shown of ${values().size}"
        }
    }
}

/** A switch for each [OverlayButton]. The menu reads them each time it's drawn. */
internal class OverlayButtonsPage(private val fix: Fix, private val changed: () -> Unit) : SettingsPage() {
    private val settings get() = fix.settings

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle("Voice overlay buttons")
        setActionBarSubtitle("Voice and video calls")
        val context = linearLayout.context
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        for (button in OverlayButton.values()) {
            val row = Utils.createCheckedSetting(context, CheckedSetting.ViewType.SWITCH, button.title, null)
            row.isChecked = button.isShown(settings)
            row.setOnCheckedListener { shown ->
                button.show(settings, shown)
                changed()
            }
            fix.plugin.settingsCards.dress(row, linearLayout)
            addView(row)
        }
    }
}
