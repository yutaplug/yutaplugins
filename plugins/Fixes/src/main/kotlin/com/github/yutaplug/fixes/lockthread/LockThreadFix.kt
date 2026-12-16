package com.github.yutaplug.fixes.lockthread

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.utils.RxUtils.await
import com.discord.api.channel.Channel
import com.discord.restapi.RestAPIParams
import com.discord.utilities.drawable.DrawableCompat
import com.discord.utilities.rest.RestAPI
import com.discord.widgets.channels.list.WidgetChannelsListItemThreadActions
import com.github.yutaplug.fixes.Fix

/**
 * Lock Thread and Unlock Thread in a thread's long-press menu, for people who can manage threads. 126.21 only locks
 * a thread along with archiving it (Archive Now does both for moderators), so an open one couldn't be locked.
 */
internal class LockThreadFix :
    Fix(
        "LockThreads",
        "Lock threads",
        "Adds Lock Thread and Unlock Thread (Lock Post in forums) to the menu that opens when you hold a thread, if you " +
            "can manage threads. In a locked thread, only people who can manage threads can send messages or open it " +
            "again once it's archived.",
    ) {
    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsListItemThreadActions::class.java.getDeclaredMethod(
                "configureUI",
                WidgetChannelsListItemThreadActions.Model::class.java,
            ),
            Hook { call ->
                bind(
                    call.thisObject as WidgetChannelsListItemThreadActions,
                    call.args[0] as WidgetChannelsListItemThreadActions.Model,
                )
            },
        )
    }

    override fun stop(context: Context) {}

    private fun bind(sheet: WidgetChannelsListItemThreadActions, model: WidgetChannelsListItemThreadActions.Model) {
        val root = sheet.view ?: return
        val thread = model.channel
        val state = thread.B()
        val existing = root.findViewById<TextView>(rowId)
        // isModerator: has Manage Threads. (canManageThread is also true for the thread's own creator, who can't lock.)
        if (state == null || !model.isModerator) {
            existing?.visibility = View.GONE
            return
        }
        val row = existing ?: addRow(root) ?: return
        val locked = state.d()
        val noun = if (model.parentChannel?.D() in FORUMS) "Post" else "Thread"
        row.visibility = View.VISIBLE
        row.text = (if (locked) "Unlock " else "Lock ") + noun
        row.setOnClickListener {
            sheet.dismiss()
            Utils.threadPool.execute { setLocked(thread, state.b(), !locked, noun) }
        }
    }

    /** A copy of the menu's Unarchive row, right after it: next to the archive settings, whichever of them shows. */
    private fun addRow(root: View): TextView? {
        val unarchiveId = Utils.getResId("channels_list_item_thread_actions_unarchive", "id")
        val unarchive = root.findViewById<View>(unarchiveId) ?: return null
        val list = unarchive.parent as? ViewGroup ?: return null
        val menu = LayoutInflater.from(root.context)
            .inflate(Utils.getResId("widget_channels_list_item_thread_actions", "layout"), list, false)
        val row = menu.findViewById<TextView>(unarchiveId) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = rowId
        // Like the menu's own icons, the theme's drawable, which already has its color and 60% opacity: not tinted.
        val lock = DrawableCompat.getThemedDrawableRes(root, Utils.getResId("ic_lock", "attr"), 0)
        if (lock != 0) {
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(ContextCompat.getDrawable(root.context, lock), null, null, null)
        }
        list.addView(row, list.indexOfChild(unarchive) + 1)
        return row
    }

    private fun setLocked(thread: Channel, archived: Boolean, locked: Boolean, noun: String) {
        // Discord only changes an archived thread when the same request opens it, so it's archived again afterwards.
        val error = edit(thread.k(), RestAPIParams.ThreadSettings(if (archived) false else null, locked, null))
        if (error != null) {
            logger.error("Couldn't change the lock of thread ${thread.k()}", error)
            Utils.showToast("Couldn't ${if (locked) "lock" else "unlock"} the ${noun.lowercase()}")
            return
        }
        val done = "$noun ${if (locked) "locked" else "unlocked"}"
        val archiveError = if (archived) edit(thread.k(), RestAPIParams.ThreadSettings(true, null, null)) else null
        if (archiveError != null) logger.error("Couldn't archive thread ${thread.k()} again", archiveError)
        Utils.showToast(if (archiveError == null) done else "$done, but it couldn't be archived again")
    }

    private fun edit(threadId: Long, change: RestAPIParams.ThreadSettings): Throwable? =
        RestAPI.getApi().editThread(threadId, change).await().second

    private companion object {
        /** Forum and media channels, whose threads are posts. */
        val FORUMS = setOf(15, 16)
    }
}
