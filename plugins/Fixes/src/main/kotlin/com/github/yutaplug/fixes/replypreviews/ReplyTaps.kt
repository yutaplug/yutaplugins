package com.github.yutaplug.fixes.replypreviews

import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.discord.models.domain.ModelUserRelationship
import com.discord.models.user.CoreUser
import com.discord.stores.StoreMessageReplies
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.OpenActivities

/**
 * Tapping the line above a reply. Discord only sets what a tap does when the message replied to is loaded and its
 * author isn't blocked, and never clears it. Chat rows are reused, so on any other such line ("Blocked message.", a
 * deleted or not loaded message, the line above a command's answer) a tap jumped to the message of whichever reply the
 * row showed before: another message, channel or server.
 */
internal object ReplyTaps {
    private val lineId by lazy { Utils.getResId("chat_list_adapter_item_text_decorator", "id") }
    private val leadingId by lazy { Utils.getResId("chat_list_adapter_item_reply_leading_views", "id") }

    /**
     * After Discord filled the row in. [reply] is null for a line that isn't above a reply. With [jumps], a reply to
     * someone you blocked jumps to their message too.
     */
    fun fix(row: View, reply: MessageEntry.ReplyData?, jumps: HiddenJumps?) {
        val blocked = reply != null && reply.isRepliedUserBlocked
        val loaded = reply?.messageState is StoreMessageReplies.MessageState.Loaded && reply.messageEntry != null
        if (!blocked && loaded) return
        val line = row.findViewById<View>(lineId) ?: return
        val message = (reply?.messageState as? StoreMessageReplies.MessageState.Loaded)?.message
        if (blocked && jumps != null && message != null) {
            line.setOnClickListener { jumps.jumpTo(message) }
        } else if (blocked) {
            val name = nameOf(reply)
            val ignored = isOnlyIgnored(reply)
            line.setOnClickListener { explain(it.context, name, ignored) }
        } else if (line.hasOnClickListeners()) {
            line.setOnClickListener(null)
            // Taps go to the message itself again.
            line.isClickable = false
        }
    }

    /**
     * Lets taps on the server tag in the line above a reply through to the line. Aliucord's Decorations adds the tag
     * after the name and opens the server's profile when it's tapped, but it's small there and easy to hit by accident.
     * The tag next to the message's own author still opens it.
     */
    fun freeTag(row: View) {
        val leading = row.findViewById<View>(leadingId) as? ViewGroup ?: return
        var i = leading.childCount
        while (--i >= 0) {
            val view = leading.getChildAt(i)
            if (!view.isClickable || !view.javaClass.name.endsWith(".GuildTagView")) continue
            view.setOnClickListener(null)
            // Setting a listener, even none, makes a view clickable.
            view.isClickable = false
            return
        }
    }

    /** The blocked author's name as the chat shows it, or their username. */
    private fun nameOf(reply: MessageEntry.ReplyData): String? {
        val message = (reply.messageState as? StoreMessageReplies.MessageState.Loaded)?.message ?: return null
        val author = CoreUser(message.author ?: return null)
        return reply.messageEntry?.nickOrUsernames?.get(author.id) ?: author.username
    }

    /** "Hide ignored messages too" (Hide blocked messages) has the chat treat ignored people like blocked ones. */
    private fun isOnlyIgnored(reply: MessageEntry.ReplyData): Boolean {
        val message = (reply.messageState as? StoreMessageReplies.MessageState.Loaded)?.message ?: return false
        val id = CoreUser(message.author ?: return false).id
        return StoreStream.getUserRelationships().relationships[id] != ModelUserRelationship.TYPE_BLOCKED
    }

    /** Newer Discord's answer to the same tap. */
    private fun explain(context: Context, name: String?, ignored: Boolean) {
        var current: Context? = context
        while (current !is FragmentActivity && current is ContextWrapper) current = current.baseContext
        val activity = current as? FragmentActivity ?: OpenActivities.front() as? FragmentActivity ?: return
        val dialog = ConfirmDialog()
            .setTitle(if (ignored) "Soo... you ignored this person" else "Soo... you blocked this person")
            .setDescription(
                "You'll need to ${if (ignored) "unignore" else "unblock"} ${name ?: "them"} before you can jump to " +
                    "their message.",
            )
        dialog.show(activity.supportFragmentManager, "FixesBlockedReply")
        try {
            activity.supportFragmentManager.executePendingTransactions()
            dialog.okButton.setText("Okay")
            dialog.cancelButton.visibility = View.GONE
        } catch (_: Throwable) {
            // Only its looks: it still says the same, with OK and Cancel.
        }
    }
}
