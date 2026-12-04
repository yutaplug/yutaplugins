package com.github.yutaplug.fixes.messagegestures

import android.content.Context
import android.os.SystemClock
import android.view.ViewConfiguration
import com.aliucord.patcher.Hook
import com.discord.models.message.Message
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterEventsHandler
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption

/**
 * Double-tapping a message in chat replies to it, or edits it when it's yours (or, with "Delete messages", asks to
 * delete it when you can; only when it's yours with "Delete only your own messages"). Taps on a message (its text,
 * attachments and embeds) reach the chat's `onMessageClicked`, which does nothing for a normal message, so two of
 * them on the same message in quick succession make a double tap.
 */
internal class TapTapFix :
    Fix(
        "TapTap",
        "Tap tap",
        "Double-tap a message to reply to it, or to edit it when it's yours.",
    ) {
    private val editOwnOption = FixOption(
        "tapTapEditOwn",
        "Edit your own messages",
        "Double-tapping one of your own messages edits it. Turn it off to reply to it instead.",
        true,
    )

    private val keyboardOption = FixOption(
        "tapTapKeyboard",
        "Open the keyboard",
        "Opens the keyboard after a double tap, so you can start typing right away.",
        false,
    )

    private val deleteOption = FixOption(
        "tapTapDelete",
        "Delete messages",
        "Double-tapping a message you can delete asks to delete it, instead of replying or editing.",
        false,
    )

    private val deleteOwnOnlyOption = FixOption(
        "tapTapDeleteOwnOnly",
        "Delete only your own messages",
        "With Delete messages on, only your own messages are deleted by a double tap. Others' messages you can " +
            "delete (as a moderator) are replied to instead.",
        true,
    )

    override val fixOptions get() = listOf(editOwnOption, keyboardOption, deleteOption, deleteOwnOnlyOption)

    /** Options are read at each double tap. */
    override fun onOptionChanged(option: FixOption) {}

    private var lastMessage = 0L
    private var lastTapAt = 0L

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterEventsHandler::class.java.getDeclaredMethod(
                "onMessageClicked",
                Message::class.java,
                Boolean::class.javaPrimitiveType,
            ),
            Hook { call ->
                // True for a thread's starter message, whose tap jumps to it.
                if (call.args[1] == true) return@Hook
                val message = call.args[0] as Message
                val now = SystemClock.uptimeMillis()
                val second = message.id == lastMessage && now - lastTapAt <= ViewConfiguration.getDoubleTapTimeout()
                if (!second) {
                    lastMessage = message.id
                    lastTapAt = now
                    return@Hook
                }
                lastMessage = 0L
                val deletable = isOptionOn(deleteOption) &&
                    (!isOptionOn(deleteOwnOnlyOption) || QuickActions.isOwn(message)) &&
                    QuickActions.canDelete(message)
                if (deletable) {
                    QuickActions.confirmDelete(message, null)
                    return@Hook
                }
                if (QuickActions.replyOrEdit(message, isOptionOn(editOwnOption)) && isOptionOn(keyboardOption)) {
                    QuickActions.openKeyboard(null)
                }
            },
        )
    }

    override fun stop(context: Context) {
        lastMessage = 0L
    }
}
