package com.github.yutaplug.fixes

import androidx.fragment.app.FragmentManager
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog

/**
 * The settings' tip about Aliucord crashing while it opens, which no plugin can fix (see notes/crashes.md): it points to
 * the patcher website, whose APKs have a fix. Shown in every Aliucord, also one that has it.
 */
internal object StartupCrashTip {
    const val MESSAGE = "Tired of Aliucord crashing several times when you open it? Tap to see how to fix it."

    /** Saved once the tip isn't wanted anymore. */
    const val DISMISSED = "startupCrashTipDismissed"

    private const val PATCHER = "https://yutaplug.github.io/Aliucord/patcher/"

    fun explain(manager: FragmentManager, never: () -> Unit) {
        val dialog = ConfirmDialog()
        dialog.setTitle("Fix crashes when opening")
            .setDescription(
                "Aliucord can crash while it opens, sometimes many times in a row. It happens before plugins load, so " +
                    "Fixes can't stop it.\n\nThe Aliucord patcher, a website by the maker of Fixes, makes an Aliucord " +
                    "with an experimental fix for it. Pick \"Update\" there to stay logged in.",
            )
            .setOnOkListener {
                dialog.dismiss()
                Utils.launchUrl(PATCHER)
            }
        dialog.show(manager, "FixesStartupCrash")
        try {
            manager.executePendingTransactions()
            dialog.okButton.setText("Open patcher")
            dialog.cancelButton.setText("Not now")
            ReplacePluginsDialog.makeBodyScroll(dialog)
            ReplacePluginsDialog.addNeverButton(dialog, "Don't show again") {
                dialog.dismiss()
                never()
            }
        } catch (error: Throwable) {
            Logger("Fixes").error("Could not set up the startup crash dialog", error)
        }
    }
}
