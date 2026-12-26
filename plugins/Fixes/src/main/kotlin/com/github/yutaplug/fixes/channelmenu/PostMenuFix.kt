package com.github.yutaplug.fixes.channelmenu

import android.content.Context
import android.view.View
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.channel.Channel
import com.discord.stores.StoreStream
import com.discord.widgets.channels.list.WidgetChannelsListItemThreadActions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.channellist.ChannelListParts

/**
 * What newer Discord's menu from holding a forum post or a thread has and 126.21's doesn't: Follow, Close, Pin and
 * Delete, and emojis to react to the post with. Who gets which is as in Discord's web client. Lock, Copy Link and
 * Change Tags are fixes of their own.
 */
internal class PostMenuFix :
    Fix(
        "PostMenu",
        "Post and thread options",
        "The menu from holding a forum post gets newer Discord's options: react to the post, follow, close, pin and delete " +
            "it. Threads get Join, Close and Delete. You only see what you're allowed to do.",
    ) {
    private val reactions = FixOption(
        "postMenuReactions",
        "Emojis to react with",
        "Shows your recent emojis at the top of a forum post's menu. Tap one to react to the post without opening it.",
        true,
    )

    override val fixOptions get() = listOf(reactions)

    /** Read each time a menu opens. */
    override fun onOptionChanged(option: FixOption) {}

    private val joinId = View.generateViewId()
    private val closeId = View.generateViewId()
    private val pinId = View.generateViewId()
    private val deleteId = View.generateViewId()

    private val actions by lazy { PostActions(logger) }

    override fun start(context: Context) {
        patcher.patch(
            ThreadRows.setUp,
            Hook { call ->
                val model = call.args[0] as? WidgetChannelsListItemThreadActions.Model ?: return@Hook
                try {
                    bind(call.thisObject as WidgetChannelsListItemThreadActions, model)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the options to a thread's menu", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun bind(sheet: WidgetChannelsListItemThreadActions, model: WidgetChannelsListItemThreadActions.Model) {
        val thread = model.channel
        val state = thread.B() ?: return
        val archived = state.b()
        val post = ThreadRows.isPost(model)
        val noun = if (post) "Post" else "Thread"
        // The server's moderation queue, whose posts Discord manages itself.
        val isReport = (model.parentChannel?.g() ?: 0L) and REPORT_CHANNEL != 0L

        if (post) renameRows(sheet)

        val canJoin = model.joinedThread == null && !archived && !isLurking(thread)
        show(sheet, joinId, ThreadRows.NOTIFICATIONS, canJoin, if (post) "Follow Post" else "Join Thread", "ic_person_add_new_white_24dp") {
            actions.join(thread, post)
        }

        val canClose = !archived && !isReport && (model.isModerator || (model.canManageThread && !state.d()))
        show(sheet, closeId, ThreadRows.UNARCHIVE, canClose, "Close $noun", "ic_close_24dp") { actions.close(thread, noun) }

        val pinned = PostActions.isPinned(thread)
        show(sheet, pinId, ThreadRows.UNARCHIVE, post && model.isModerator, if (pinned) "Unpin Post" else "Pin Post", "ic_pin_24dp") {
            if (pinned) actions.unpin(thread) else actions.pin(thread, ChannelListParts.activityOf(sheet.requireContext()))
        }

        // Authors can take back a post nobody has answered yet, and otherwise only their own message in it.
        val isMine = post && thread.t() == model.meUser.id
        val canDelete = !isReport && (model.isModerator || (isMine && !archived))
        val whole = model.isModerator || thread.o() == 0
        show(sheet, deleteId, ThreadRows.LEAVE, canDelete, if (whole) "Delete $noun" else "Delete Message", "ic_delete_24dp", true) {
            actions.delete(thread, noun, model.isModerator, ChannelListParts.activityOf(sheet.requireContext()))
        }

        val canReact = post && !archived && settings.getBool(reactions.key, reactions.default) && PostReactions.isAllowed(thread)
        PostReactions.bind(this, sheet, thread, canReact)
    }

    /** Sets up one of the rows, which is only made once it's needed. */
    private fun show(
        sheet: WidgetChannelsListItemThreadActions,
        id: Int,
        after: String,
        shown: Boolean,
        text: String,
        icon: String,
        danger: Boolean = false,
        onClick: () -> Unit,
    ) {
        if (!shown) {
            sheet.view?.findViewById<View>(id)?.visibility = View.GONE
            return
        }
        val row = ChannelListParts.threadSheetRow(sheet, id, Utils.getResId(after, "id")) ?: return
        row.visibility = View.VISIBLE
        ChannelListParts.label(row, text, icon, danger)
        row.setOnClickListener {
            onClick()
            sheet.dismiss()
        }
    }

    /** Discord's own rows say "Thread" for posts too, though it has the texts for posts. */
    private fun renameRows(sheet: WidgetChannelsListItemThreadActions) {
        rename(sheet, ThreadRows.EDIT, "forum_post_settings")
        rename(sheet, ThreadRows.UNARCHIVE, "unarchive_forum_post")
        rename(sheet, ThreadRows.LEAVE, "leave_forum_post")
    }

    private fun rename(sheet: WidgetChannelsListItemThreadActions, row: String, text: String) {
        val id = Utils.getResId(text, "string")
        if (id != 0) sheet.view?.findViewById<TextView>(Utils.getResId(row, "id"))?.setText(id)
    }

    /** Looking at a server without having joined it. */
    private fun isLurking(thread: Channel): Boolean =
        StoreStream.getLurking().`isLurking$app_productionGoogleRelease`(thread.i())

    private companion object {
        /** Channel flag IS_MODERATOR_REPORT_CHANNEL. */
        const val REPORT_CHANNEL = 1L shl 19
    }
}
