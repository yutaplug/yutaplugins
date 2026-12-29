package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.discord.widgets.chat.list.entries.ReactionsEntry
import com.discord.widgets.chat.list.model.WidgetChatListModel
import com.discord.widgets.chat.list.model.WidgetChatListModelMessages
import com.discord.widgets.chat.pins.WidgetChannelPinnedMessages
import com.discord.widgets.search.results.WidgetSearchResults
import com.discord.widgets.user.WidgetUserMentions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption

/**
 * Takes the rows with reactions out of the finished lists of messages, once each time a list is made, so nothing is
 * done per row. The messages keep their reactions, so the message menu's Reactions row still shows them.
 */
internal class HideReactionsFix :
    Fix(
        "NoReactions",
        "Hide reactions",
        "Hides the reactions under messages in chats, search, pins and mentions. To see a message's reactions, hold it " +
            "and tap Reactions.",
    ) {
    private val menuEmojis = FixOption(
        "hideMenuReactions",
        "Hide the emojis in the message menu",
        "Also hides the row of emojis to react with at the top of the menu from holding a message.",
        false,
    )

    override val fixOptions = listOf(menuEmojis)

    /** Off before the hooks are gone, so that the lists made after turning it off are Discord's own. */
    @Volatile private var hiding = false

    override fun start(context: Context) {
        hideRows()
        hideMenuEmojis()
        hiding = true
        remakeChat()
    }

    override fun stop(context: Context) {
        hiding = false
        remakeChat()
    }

    /** Read each time the menu is filled in. */
    override fun onOptionChanged(option: FixOption) {}

    private fun hideRows() {
        val lists = listOf(
            // The chat's, also with the message a new thread is made from. Search preview only makes the second one.
            WidgetChatListModel::class.java,
            WidgetChatListModelMessages::class.java,
            WidgetSearchResults.Model::class.java,
            WidgetChannelPinnedMessages.Model::class.java,
            WidgetUserMentions.Model::class.java,
        )
        for (model in lists) {
            // Not the longer one for default arguments, which calls it too (and isn't marked as synthetic in Discord).
            val constructor = model.declaredConstructors.minByOrNull { it.parameterTypes.size }!!
            val rows = constructor.parameterTypes.indexOfFirst { it == List::class.java }
            patcher.patch(
                constructor,
                PreHook { call ->
                    if (!hiding) return@PreHook
                    val entries = call.args[rows] as? List<*> ?: return@PreHook
                    if (entries.any { it is ReactionsEntry }) call.args[rows] = entries.filter { it !is ReactionsEntry }
                },
            )
        }
    }

    /** Modern message menu, which runs after this, then leaves out its line about double tapping too. */
    private fun hideMenuEmojis() {
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                if (!isOptionOn(menuEmojis)) return@Hook
                (call.thisObject as WidgetChatListActions).view
                    ?.findViewById<View>(Utils.getResId("dialog_chat_actions_add_reaction_emojis_list", "id"))
                    ?.visibility = View.GONE
            },
        )
    }

    /** The open chat makes its rows again when the blocked messages you opened change. No message has this id. */
    private fun remakeChat() = StoreStream.getChat().toggleBlockedMessageGroup(REMAKE_ID)

    private companion object {
        /** Not one of those Hide blocked messages uses, 1 to 3. */
        const val REMAKE_ID = 4L
    }
}
