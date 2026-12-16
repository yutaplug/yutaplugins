package com.github.yutaplug.fixes.welcomereplies

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.message.MessageTypes
import com.discord.models.message.Message
import com.discord.utilities.permissions.PermissionUtils
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.github.yutaplug.fixes.Fix

/**
 * Reply in the menu of "... joined the server" messages. 126.21 only shows the row for what people and apps wrote,
 * but it sets the row up for every message, and draws replies to these messages (its "Wave to say hi" makes them).
 */
internal class WelcomeRepliesFix :
    Fix(
        "welcomeReplies",
        "Reply to welcome messages",
        "Adds Reply to the menu of the messages shown when someone joins a server. Works with Swipe to " +
            "reply too.",
    ) {
    override fun start(context: Context) {
        isOn = true
        val replyId = Utils.getResId("dialog_chat_actions_reply", "id")
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                val model = call.args[0] as WidgetChatListActions.Model
                // Type 0 is the chat; the menu in the pinned messages has no Reply.
                if (model.type != 0 || !isWelcome(model.message)) return@Hook
                if (!PermissionUtils.can(SEND_AND_READ_HISTORY, model.permissions)) return@Hook
                val menu = (call.thisObject as WidgetChatListActions).view ?: return@Hook
                menu.findViewById<View>(replyId)?.visibility = View.VISIBLE
            },
        )
    }

    override fun stop(context: Context) {
        isOn = false
    }

    companion object {
        /** What Discord's menu asks for to show Reply: sending messages and reading the channel's history. */
        private const val SEND_AND_READ_HISTORY = 67584L

        /** Whether the fix is on, for Swipe to reply. */
        @Volatile var isOn = false
            private set

        fun isWelcome(message: Message): Boolean = message.type == MessageTypes.USER_JOIN
    }
}
