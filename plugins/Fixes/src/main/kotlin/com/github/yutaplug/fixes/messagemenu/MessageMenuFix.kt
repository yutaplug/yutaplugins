package com.github.yutaplug.fixes.messagemenu

import android.widget.LinearLayout
import com.aliucord.Utils
import com.discord.app.AppBottomSheet
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.github.yutaplug.fixes.FixAction

/** The menu from holding a message, with its rows in the user's order. */
internal class MessageMenuFix :
    MenuFix(
        "HideMessageChatActions",
        "Message menu",
        "Hide the options you don't use in the menu from holding a message, drag the others into the order you want, " +
            "and put the ones you rarely need behind \"Show more\". Options added by Fixes and other plugins work too.",
        MessageRows,
        WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
    ) {
    override val plainRowId get() = "dialog_chat_actions_copy"
    override val menuLayout get() = "widget_chat_list_actions"

    override val fixActions
        get() = listOf(
            FixAction("Choose and sort the options", "Pick which options the menu shows, and drag them into the order you want.", isPage = true) {
                Utils.openPageWithProxy(
                    it,
                    MenuPage(
                        "Message menu",
                        "Drag an option to move it, or tap it to pick where it goes. Message and Mention start hidden. An " +
                            "option you don't see here is added by a plugin: open the menu once on a message that has it.",
                        "Reset the message menu?",
                        "The options go back to their usual places, and Message and Mention are hidden again.",
                        layout,
                    ),
                )
            },
        )

    private val authorRows by lazy { AuthorRows(layout) }

    override fun addRows(sheet: AppBottomSheet, list: LinearLayout, model: Any) =
        authorRows.update(sheet as WidgetChatListActions, list, model as WidgetChatListActions.Model)
}
