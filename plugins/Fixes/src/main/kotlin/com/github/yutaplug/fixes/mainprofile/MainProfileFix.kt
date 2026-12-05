package com.github.yutaplug.fixes.mainprofile

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StoreStream
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.copyuserinfo.CopyInfoSheet
import b.a.a.d.a as UserActionsDialog

/**
 * "View Main Profile" in the ⋮ menu of a server profile, like newer Discord: it closes the server profile and opens
 * the person's own one (the same sheet with no server or channel, so no server nickname, avatar, banner or bio).
 * The menu (`UserActionsDialog`) only gets the user and channel, so the server comes from the profile sheet it was
 * opened from, or else from that channel.
 */
internal class MainProfileFix :
    Fix(
        "MainProfile",
        "View main profile",
        "Adds View Main Profile to the ⋮ menu of a profile opened in a server, to see the person's own profile " +
            "instead of their server profile.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            UserActionsDialog::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val menu = call.thisObject as UserActionsDialog
                val args = menu.arguments ?: return@Hook
                val userId = args.getLong(EXTRA_USER_ID, 0L)
                if (userId == 0L) return@Hook
                try {
                    val sheet = profileSheet(menu, userId)
                    if (serverOf(sheet, args.getLong(EXTRA_CHANNEL_ID, 0L)) == 0L) return@Hook
                    val row = addRow(call.args[0] as View) ?: return@Hook
                    row.setOnClickListener { openMain(menu, sheet, userId) }
                } catch (e: Throwable) {
                    logger.error("Couldn't add View Main Profile", e)
                }
            },
        )
    }

    /** The profile sheet the menu was opened from: Discord shows the menu on the sheet's own fragment manager. */
    private fun profileSheet(menu: UserActionsDialog, userId: Long): WidgetUserSheet? = try {
        menu.parentFragmentManager.fragments.firstOrNull {
            it is WidgetUserSheet && it.arguments?.getLong(ARG_USER_ID) == userId
        } as? WidgetUserSheet
    } catch (_: Throwable) {
        null
    }

    /** The server whose profile is shown: the sheet's own, else its channel's; 0 for a main profile. */
    private fun serverOf(sheet: WidgetUserSheet?, menuChannelId: Long): Long {
        val sheetArgs = sheet?.arguments
        val guildId = sheetArgs?.getLong(ARG_GUILD_ID, 0L) ?: 0L
        if (guildId != 0L) return guildId
        val channelId = sheetArgs?.getLong(ARG_CHANNEL_ID, 0L)?.takeIf { it != 0L } ?: menuChannelId
        if (channelId == 0L) return 0L
        return StoreStream.getChannels().getChannel(channelId)?.i() ?: 0L
    }

    private fun openMain(menu: UserActionsDialog, sheet: WidgetUserSheet?, userId: Long) {
        val manager = try {
            menu.parentFragmentManager
        } catch (_: Throwable) {
            return
        }
        menu.dismiss()
        sheet?.dismiss()
        // Discord's sheets don't show while one with their tag is still there, and dismiss() only queues the
        // removal: run it now, or the server profile, still there, keeps the main one from opening.
        try {
            manager.executePendingTransactions()
        } catch (e: Throwable) {
            logger.error("Couldn't close the server profile", e)
        }
        WidgetUserSheet.show(userId, manager)
    }

    /** A copy of the menu's Remove Friend row, placed before Block. */
    private fun addRow(root: View): TextView? {
        val anchor = root.findViewById<View>(Utils.getResId("user_actions_dialog_block_item", "id")) ?: return null
        val container = anchor.parent as? ViewGroup ?: return null
        val template = LayoutInflater.from(root.context)
            .inflate(Utils.getResId("user_actions_dialog", "layout"), null) as ViewGroup
        val row = template.findViewById<TextView>(Utils.getResId("user_actions_dialog_remove_friend_item", "id"))
            ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = View.NO_ID
        row.text = "View Main Profile"
        row.visibility = View.VISIBLE
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(
            CopyInfoSheet.menuIcon(root.context, "ic_account_circle_white_24dp"),
            null,
            null,
            null,
        )
        container.addView(row, container.indexOfChild(anchor))
        return row
    }

    override fun stop(context: Context) {}

    private companion object {
        const val EXTRA_USER_ID = "com.discord.intent.extra.EXTRA_USER_ID"
        const val EXTRA_CHANNEL_ID = "com.discord.intent.extra.EXTRA_CHANNEL_ID"
        const val ARG_USER_ID = "ARG_USER_ID"
        const val ARG_CHANNEL_ID = "ARG_CHANNEL_ID"
        const val ARG_GUILD_ID = "ARG_GUILD_ID"
    }
}
