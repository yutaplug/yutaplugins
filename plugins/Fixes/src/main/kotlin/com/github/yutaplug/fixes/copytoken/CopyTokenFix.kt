package com.github.yutaplug.fixes.copytoken

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.patcher.Hook
import com.discord.utilities.rest.RestAPI
import com.discord.widgets.settings.account.WidgetSettingsAccount
import com.github.yutaplug.fixes.Fix
import com.lytefast.flexinput.R

/** A Copy Token row in My Account, under Delete Account. It warns first, since a token gives full access. */
internal class CopyTokenFix :
    Fix(
        "copyToken",
        "Copy token",
        "Adds a Copy Token button to My Account, under Account Management. It warns you before copying: anyone with " +
            "your token has full access to your account.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            WidgetSettingsAccount::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call -> addRow(call.thisObject as WidgetSettingsAccount, call.args[0] as View) },
        )
    }

    override fun stop(context: Context) {}

    private fun addRow(page: WidgetSettingsAccount, view: View) {
        val delete = view.findViewById<TextView>(Utils.getResId("settings_account_private_data_delete", "id")) ?: return
        val rows = delete.parent as? ViewGroup ?: return
        val row = TextView(delete.context, null, 0, R.i.UiKit_Settings_Item)
        row.text = "Copy Token"
        // Delete Account's red.
        row.setTextColor(delete.textColors)
        row.setOnClickListener { warn(page) }
        rows.addView(row, rows.indexOfChild(delete) + 1, LinearLayout.LayoutParams(delete.layoutParams as LinearLayout.LayoutParams))
    }

    private fun warn(page: WidgetSettingsAccount) {
        val dialog = ConfirmDialog()
        dialog
            .setTitle("Copy your token?")
            .setDescription(
                "Anyone with your token can get into your account without your password or two-factor code. They can read " +
                    "your messages, and send messages as you.\n\nNever share it or paste it anywhere you don't trust. " +
                    "Nobody from Discord or Aliucord will ask for it.\n\nUsing it in another app can log you out here, and make " +
                    "the token stop working. It's safer to log in separately in that app.\n\nIf someone got it, change your password: that " +
                    "makes a new token.",
            )
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                copy()
            }
        dialog.show(page.parentFragmentManager, "FixesCopyToken")
    }

    private fun copy() {
        val token = RestAPI.AppHeadersProvider.INSTANCE.authToken
        if (token.isNullOrEmpty()) {
            Utils.showToast("Couldn't get your token")
            return
        }
        val clip = ClipData.newPlainText("Token", token)
        // Android 13+ shows what was copied on screen, unless it's marked as sensitive.
        if (Build.VERSION.SDK_INT >= 24) {
            clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        }
        (Utils.appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
        Utils.showToast("Copied your token. Don't share it with anyone")
    }
}
