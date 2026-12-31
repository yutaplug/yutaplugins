package com.github.yutaplug.fixes.compactmessages

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreMessageState
import com.discord.utilities.textprocessing.MessagePreprocessor
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemSystemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.ChatRows
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.emptytext.EmptyTextGapFix
import de.robv.android.xposed.XC_MethodHook

/**
 * Discord desktop's compact message display, the IRC style: the time in a narrow column, then the name and the text on
 * one line.
 *
 * Rows are changed once, when the chat's list makes them ([CompactRow], [CompactSystemRow]), and never changed back:
 * turning this on or off has the open chats make their rows again. The column is as wide as Discord's own space for the
 * profile picture, so attachments, embeds, reactions and the bar of forwards line up with the text without changes.
 * Other lists of messages (search, pins, mentions) keep Discord's look, as on desktop.
 */
internal class CompactMessagesFix :
    Fix(
        "IRC",
        "Compact messages",
        "Shows chats in an IRC style, like compact mode on desktop: the time, the name and the message on one line, " +
            "so more messages fit on the screen.",
    ) {
    private val avatars = FixOption(
        "compactMessagesAvatars",
        "Show profile pictures",
        "Shows a small profile picture before each name.",
        false,
    )

    private val roleIcons = FixOption(
        "compactMessagesRoleIcons",
        "Show role icons",
        "Shows people's role icons after their names.",
        false,
    )

    private val avatarsLeft = FixOption(
        "compactMessagesAvatarsLeft",
        "Profile pictures next to the time",
        "Moves the pictures to the left, so names line up with the text. With a 12-hour clock or a very large font there's " +
            "no room, and they stay where they are.",
        false,
    )

    private val hideTags = FixOption(
        "compactMessagesHideTags",
        "Hide server tags",
        "Hides the server tags after names and above replies.",
        false,
    )

    private val textBelow = FixOption(
        "compactMessagesTextBelow",
        "Text below the name",
        "Starts each message on the line under the name instead of next to it.",
        false,
    )

    private val grouping = FixOption(
        "compactMessagesGrouping",
        "Group messages",
        "Shows the name only once when someone sends several messages in a row.",
        false,
    )

    override val fixOptions: List<FixOption> = listOf(avatars, avatarsLeft, roleIcons, hideTags, textBelow, grouping)

    override fun blockedReason(option: FixOption): String? =
        if (option === avatarsLeft && !isOptionOn(avatars)) "Turn on Show profile pictures first." else null

    private val listId by lazy { Utils.getResId("chat_list_recycler", "id") }
    private val textId by lazy { Utils.getResId("chat_list_adapter_item_text", "id") }

    /** While Discord fills in a compact row (main thread). */
    private var fillingRow = false

    override fun start(context: Context) {
        val style = CompactStyle(
            avatars = isOptionOn(avatars),
            avatarsLeft = isOptionOn(avatars) && isOptionOn(avatarsLeft),
            roleIcons = isOptionOn(roleIcons),
            serverTags = !isOptionOn(hideTags),
            textBelow = isOptionOn(textBelow),
        )
        val groups = isOptionOn(grouping)
        // Messages of only emojis show them three times as big, which leaves room for few messages.
        patcher.patch(
            MessagePreprocessor::class.java.getDeclaredConstructor(
                java.lang.Long.TYPE,
                StoreMessageState.State::class.java,
                List::class.java,
                java.lang.Boolean.TYPE,
                Int::class.javaObjectType,
            ),
            PreHook { call -> if (fillingRow && Looper.myLooper() === Looper.getMainLooper()) call.args[3] = false },
        )
        patcher.patch(
            WidgetChatListAdapter::class.java.getDeclaredMethod("onCreateViewHolder", ViewGroup::class.java, Integer.TYPE),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    // Every message has its name here, also those grouped under the one above, unless grouping is on:
                    // Discord's row without a name already has its text where compact ones have it.
                    if (!groups && call.args[1] == ChatListEntry.MESSAGE_MINIMAL && isChat(call.thisObject)) {
                        call.args[1] = ChatListEntry.MESSAGE
                    }
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    if (!isChat(call.thisObject)) return
                    try {
                        convert(call.result, style)
                    } catch (e: Throwable) {
                        logger.error("Couldn't make a compact row", e)
                    }
                }
            },
        )
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            // After-hooks run lowest priority first: by now the others have set the name, its badges and the text, and
            // Newer forwarded messages has placed a forward's text.
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val holder = call.thisObject as WidgetChatListAdapterItemMessage
                    fillingRow = CompactRow.of(holder.itemView) != null || (groups && isGrouped(holder, call.args[1]))
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    fillingRow = false
                    val entry = call.args[1] as? MessageEntry ?: return
                    val holder = call.thisObject as WidgetChatListAdapterItemMessage
                    val row = CompactRow.of(holder.itemView)
                    if (row == null) {
                        if (groups && isGrouped(holder, entry)) hideEmptyText(holder.itemView)
                        return
                    }
                    try {
                        // Only the first of a group has the time, as on desktop (where the others show it under the mouse).
                        val hasTime = entry.type != ChatListEntry.MESSAGE_MINIMAL
                        row.show(entry.message, hasTime, (holder.adapter as WidgetChatListAdapter).recycler.width)
                    } catch (e: Throwable) {
                        logger.error("Couldn't show a compact message", e)
                    }
                }
            },
        )
        patcher.patch(
            WidgetChatListAdapterItemSystemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    val entry = call.args[1] as? MessageEntry ?: return
                    val itemView = (call.thisObject as WidgetChatListAdapterItemSystemMessage).itemView
                    try {
                        CompactSystemRow.of(itemView)?.show(entry.message)
                    } catch (e: Throwable) {
                        logger.error("Couldn't show a compact system message", e)
                    }
                }
            },
        )
        ChatRows.remake()
    }

    override fun stop(context: Context) {
        fillingRow = false
        ChatRows.remake()
    }

    private fun isChat(adapter: Any): Boolean = (adapter as WidgetChatListAdapter).recycler.id == listId

    /** Whether [holder] is one of the chat's rows without a name. */
    private fun isGrouped(holder: WidgetChatListAdapterItemMessage, entry: Any?): Boolean =
        entry is MessageEntry && entry.type == ChatListEntry.MESSAGE_MINIMAL && isChat(holder.adapter)

    /** Without it, an image grouped under another one has an empty line above it. */
    private fun hideEmptyText(row: View) {
        val text = row.findViewById<TextView>(textId) ?: return
        if (text.visibility == View.VISIBLE && EmptyTextGapFix.onlyInvisible(text.text)) text.visibility = View.GONE
    }

    private fun convert(holder: Any?, style: CompactStyle) {
        when (holder) {
            is WidgetChatListAdapterItemMessage -> {
                val row = holder.itemView
                if (row is ConstraintLayout) {
                    CompactRow.make(row, style)
                } else if (!style.avatars) {
                    // A message that failed to send keeps Discord's look, which lines up with the others without it.
                    row.findViewById<View>(Utils.getResId("chat_list_adapter_item_text_avatar", "id"))?.visibility = View.INVISIBLE
                }
            }
            is WidgetChatListAdapterItemSystemMessage -> CompactSystemRow.make(holder.itemView, style)
        }
    }
}
