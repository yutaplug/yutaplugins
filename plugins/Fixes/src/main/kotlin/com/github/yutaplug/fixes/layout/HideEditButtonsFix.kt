package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.Fix

/** Hides the row with the edit buttons on your own profile, which Discord shows again on each update of the sheet. */
internal class HideEditButtonsFix :
    Fix(
        "HideEditProfileButtons",
        "Hide edit profile buttons",
        "Hides the buttons to edit your main and per-server profile on your own profile. You can still edit them in " +
            "User Settings, and in the sheet a server's name opens.",
    ) {
    private val editRowId by lazy { Utils.getResId("user_sheet_profile_edit_container", "id") }

    override fun start(context: Context) {
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java),
            Hook { call ->
                (call.thisObject as WidgetUserSheet).view?.findViewById<View>(editRowId)?.visibility = View.GONE
            },
        )
    }

    override fun stop(context: Context) {}
}
