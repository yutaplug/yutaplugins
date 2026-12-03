package com.github.yutaplug.fixes.copyuserinfo

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.Fix
import b.a.a.d.a as UserActionsDialog

/**
 * "Copy User Info" in the ⋮ menu of a profile (`UserActionsDialog`, which gets the user and the channel the profile
 * was opened from). It loads the profile, with the server's profile when that channel is in a server, and opens
 * [CopyInfoSheet].
 */
internal class CopyUserInfoFix :
    Fix(
        "CopyUserInfo",
        "Copy user info",
        "Adds Copy User Info to the ⋮ menu of profiles: copy someone's username, display name, bio, custom status, or their " +
            "profile picture's or banner's link, or download them. Their server nickname, bio, profile picture and " +
            "banner too, when they have them.",
    ) {
    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        patcher.patch(
            UserActionsDialog::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val dialog = call.thisObject as UserActionsDialog
                val root = call.args[0] as View
                val args = dialog.arguments ?: return@Hook
                val userId = args.getLong("com.discord.intent.extra.EXTRA_USER_ID", 0L)
                if (userId == 0L) return@Hook
                val channelId = args.getLong("com.discord.intent.extra.EXTRA_CHANNEL_ID", 0L)
                try {
                    val row = menuRow(root) ?: return@Hook
                    row.setOnClickListener {
                        val activity = dialog.activity
                        dialog.dismiss()
                        if (activity != null) open(activity, userId, channelId)
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't add Copy User Info", e)
                }
            },
        )
    }

    /** A copy of the menu's Remove Friend row, first after the header. */
    private fun menuRow(root: View): TextView? {
        root.findViewById<TextView>(rowId)?.let { return it }
        val removeId = Utils.getResId("user_actions_dialog_remove_friend_item", "id")
        val anchor = root.findViewById<View>(Utils.getResId("user_actions_dialog_block_item", "id")) ?: return null
        val container = anchor.parent as? ViewGroup ?: return null
        val template = LayoutInflater.from(root.context)
            .inflate(Utils.getResId("user_actions_dialog", "layout"), null) as ViewGroup
        val row = template.findViewById<TextView>(removeId) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = rowId
        row.text = "Copy User Info"
        row.visibility = View.VISIBLE
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(CopyInfoSheet.copyIcon(root.context), null, null, null)
        container.addView(row, container.indexOfChild(anchor))
        return row
    }

    private fun open(activity: FragmentActivity, userId: Long, channelId: Long) {
        val guildId = if (channelId == 0L) 0L else StoreStream.getChannels().getChannel(channelId)?.i() ?: 0L
        Utils.threadPool.execute {
            val info = try {
                ProfileInfo.load(userId, guildId)
            } catch (e: Throwable) {
                logger.error("Couldn't load the profile", e)
                null
            }
            Utils.mainThread.post {
                if (info == null) {
                    Utils.showToast("Couldn't load their profile")
                } else if (!activity.isFinishing && !activity.isDestroyed) {
                    CopyInfoSheet(info).show(activity.supportFragmentManager, "FixesCopyUserInfo")
                }
            }
        }
    }

    override fun stop(context: Context) {}
}
