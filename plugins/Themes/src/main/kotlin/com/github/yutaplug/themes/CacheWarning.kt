package com.github.yutaplug.themes

import androidx.fragment.app.FragmentManager
import com.aliucord.api.SettingsAPI
import com.aliucord.fragments.ConfirmDialog

/**
 * After switching from the Themer plugin, Discord can keep parts of the old theme (or of no theme) until it's force
 * stopped and its cache is cleared. Said when Themes is turned on and when a theme is enabled, until "Don't ask
 * again".
 */
internal object CacheWarning {
    private const val KEY_NEVER = "cacheWarningNever"

    fun show(settings: SettingsAPI, fragments: FragmentManager) {
        if (settings.getBool(KEY_NEVER, false) || fragments.isStateSaved) return
        if (fragments.findFragmentByTag(TAG) != null) return
        val dialog = ConfirmDialog()
        dialog
            .setTitle("Theme not showing right?")
            .setDescription(
                "If parts of the app aren't themed, or look like the old theme (often after switching from the " +
                    "Themer plugin), force stop the app and clear its cache: hold the Aliucord app icon, tap App " +
                    "info, then Force stop, and Storage > Clear cache. Your themes and settings are kept.",
            )
            .setOnOkListener { dialog.dismiss() }
            .setOnCancelListener {
                settings.setBool(KEY_NEVER, true)
                dialog.dismiss()
            }
        dialog.show(fragments, TAG)
        try {
            fragments.executePendingTransactions()
            dialog.okButton.setText("OK")
            dialog.cancelButton.setText("Don't ask again")
        } catch (_: Throwable) {
        }
    }

    private const val TAG = "ThemesCacheWarning"
}
