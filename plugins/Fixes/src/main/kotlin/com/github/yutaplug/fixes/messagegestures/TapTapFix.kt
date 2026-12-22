package com.github.yutaplug.fixes.messagegestures

import android.content.Context
import android.os.SystemClock
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.models.message.Message
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterEventsHandler
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.welcomereplies.WelcomeRepliesFix

/**
 * Double-tapping a message in chat replies to it, or edits it when it's yours (or, with "Delete messages", asks to
 * delete it when you can; only when it's yours with "Delete only your own messages"). With "React to messages" it
 * reacts with the picked emoji where it would have replied, and only replies when it can't react. Taps on a message (its text,
 * attachments and embeds) reach the chat's `onMessageClicked`, which does nothing for a normal message, so two of
 * them on the same message within the picked time make a double tap.
 */
internal class TapTapFix :
    Fix(
        "TapTap",
        "Tap tap",
        "Double-tap a message to reply to it, or to edit it when it's yours. It can react with an emoji instead.",
    ) {
    private val editOwnOption = FixOption(
        "tapTapEditOwn",
        "Edit your own messages",
        "Double-tapping one of your own messages edits it. Turn it off to reply or react to it instead.",
        true,
    )

    private val reactOption = FixOption(
        "tapTapReact",
        "React to messages",
        "Double-tapping a message reacts to it instead of replying, and doing it again takes the reaction off. Your own " +
            "messages are still edited, unless you turn that off above. Where you can't react, it replies.",
        false,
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

    private val hideMenuRowsOption = FixOption(
        "tapTapHideMenuRows",
        "Hide the buttons in the message menu",
        "Holding a message no longer shows the button a double tap on it does (Reply, Edit or Delete), since a " +
            "double tap already does it.",
        false,
    )

    private val speedChoice = FixChoice(
        "tapTapSpeed",
        "Double tap speed",
        "How quickly the second tap has to follow the first.",
        listOf(
            "200 ms (fast)" to "200",
            "300 ms (Android's default)" to "300",
            "400 ms" to "400",
            "500 ms" to "500",
            "700 ms (slow)" to "700",
        ),
        "300",
    )

    override val fixOptions
        get() = listOf(editOwnOption, reactOption, keyboardOption, deleteOption, deleteOwnOnlyOption, hideMenuRowsOption)

    override val fixChoices get() = listOf(speedChoice)

    override val fixActions
        get() = listOf(
            FixAction(
                "Reaction emoji",
                "The emoji a double tap reacts with, when React to messages is on.",
                under = reactOption,
                picture = { image -> QuickReactions.show(image, reactionEmoji()) },
            ) { context ->
                pickReaction(context) {}
            },
        )

    private fun reactionEmoji() = ReactionEmoji.parse(settings.getString(EMOJI_KEY, ReactionEmoji.DEFAULT))

    /** Whether double-tapping [message] reacts to it. */
    fun reactsTo(message: Message): Boolean = started && actionFor(message) == TapAction.REACT

    /** Draws the emoji a double tap reacts with in [image]. */
    fun showReaction(image: SimpleDraweeView) = QuickReactions.show(image, reactionEmoji())

    /** Lets the user pick that emoji. */
    fun pickReaction(context: Context, onPicked: () -> Unit) = QuickReactions.pick(context) { picked ->
        settings.setString(EMOJI_KEY, picked)
        refreshOptionsPage()
        onPicked()
    }

    /** Options are read at each double tap and each opened menu. */
    override fun onOptionChanged(option: FixOption) {}

    override fun onChoiceChanged(choice: FixChoice) {}

    private enum class TapAction { REPLY, REACT, EDIT, DELETE }

    private val rowIds by lazy {
        mapOf(
            TapAction.REPLY to Utils.getResId("dialog_chat_actions_reply", "id"),
            TapAction.EDIT to Utils.getResId("dialog_chat_actions_edit", "id"),
            TapAction.DELETE to Utils.getResId("dialog_chat_actions_delete", "id"),
        )
    }

    private var lastMessage = 0L
    private var lastTapAt = 0L

    /** What a double tap on [message] does with the current options; null when it can't do anything. */
    private fun actionFor(message: Message): TapAction? {
        // Tapping "... joined the server" mentions the person or opens their profile, so a double tap never gets
        // here for it.
        if (WelcomeRepliesFix.isWelcome(message)) return null
        val own = QuickActions.isOwn(message)
        if (isOptionOn(deleteOption) && (own || !isOptionOn(deleteOwnOnlyOption)) && QuickActions.canDelete(message)) {
            return TapAction.DELETE
        }
        if (isOptionOn(editOwnOption) && QuickActions.canEdit(message)) return TapAction.EDIT
        if (isOptionOn(reactOption) && QuickReactions.canReact(message, reactionEmoji())) return TapAction.REACT
        if (QuickActions.canReply(message)) return TapAction.REPLY
        return null
    }

    private fun tapWindow(): Long = choiceOf(speedChoice).toLongOrNull() ?: 300L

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
                if (message.id != lastMessage || now - lastTapAt > tapWindow()) {
                    lastMessage = message.id
                    lastTapAt = now
                    return@Hook
                }
                lastMessage = 0L
                when (actionFor(message)) {
                    TapAction.DELETE -> QuickActions.confirmDelete(message, null)
                    TapAction.EDIT -> if (QuickActions.edit(message) && isOptionOn(keyboardOption)) {
                        QuickActions.openKeyboard(null)
                    }
                    TapAction.REACT ->
                        QuickReactions.toggle(call.thisObject as WidgetChatListAdapterEventsHandler, message, reactionEmoji())
                    TapAction.REPLY -> if (QuickActions.reply(message) && isOptionOn(keyboardOption)) {
                        QuickActions.openKeyboard(null)
                    }
                    null -> {}
                }
            },
        )

        // The message menu: hide the row a double tap already does. Not in the pins menu (type 1), where
        // double taps don't reach.
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                if (!isOptionOn(hideMenuRowsOption)) return@Hook
                val model = call.args[0] as WidgetChatListActions.Model
                if (model.type != 0) return@Hook
                val root = (call.thisObject as WidgetChatListActions).view ?: return@Hook
                try {
                    val action = actionFor(model.message) ?: return@Hook
                    val id = rowIds[action] ?: return@Hook
                    if (id != 0) root.findViewById<View>(id)?.visibility = View.GONE
                } catch (e: Throwable) {
                    logger.error("Couldn't hide the double tap's button in the message menu", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        lastMessage = 0L
    }

    private companion object {
        const val EMOJI_KEY = "tapTapReactEmoji"
    }
}
