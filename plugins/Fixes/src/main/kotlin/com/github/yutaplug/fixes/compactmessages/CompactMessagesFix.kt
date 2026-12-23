package com.github.yutaplug.fixes.compactmessages

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreMessageState
import com.discord.utilities.textprocessing.MessagePreprocessor
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemSystemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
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

    override val fixOptions: List<FixOption> = listOf(avatars, roleIcons)

    private val listId by lazy { Utils.getResId("chat_list_recycler", "id") }

    /** While Discord fills in a compact row (main thread). */
    private var fillingRow = false

    override fun start(context: Context) {
        val showAvatars = isOptionOn(avatars)
        val showRoleIcons = isOptionOn(roleIcons)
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
                    // Every message has its name here, also those grouped under the one above.
                    if (call.args[1] == ChatListEntry.MESSAGE_MINIMAL && isChat(call.thisObject)) {
                        call.args[1] = ChatListEntry.MESSAGE
                    }
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    if (!isChat(call.thisObject)) return
                    try {
                        convert(call.result, showAvatars, showRoleIcons)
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
                    fillingRow = CompactRow.of((call.thisObject as WidgetChatListAdapterItemMessage).itemView) != null
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    fillingRow = false
                    val entry = call.args[1] as? MessageEntry ?: return
                    val holder = call.thisObject as WidgetChatListAdapterItemMessage
                    val row = CompactRow.of(holder.itemView) ?: return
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
        remakeRows()
    }

    override fun stop(context: Context) {
        fillingRow = false
        remakeRows()
    }

    private fun isChat(adapter: Any): Boolean = (adapter as WidgetChatListAdapter).recycler.id == listId

    private fun convert(holder: Any?, showAvatars: Boolean, showRoleIcons: Boolean) {
        when (holder) {
            is WidgetChatListAdapterItemMessage -> {
                val row = holder.itemView
                if (row is ConstraintLayout) {
                    CompactRow.make(row, showAvatars, showRoleIcons)
                } else if (!showAvatars) {
                    // A message that failed to send keeps Discord's look, which lines up with the others without it.
                    row.findViewById<View>(Utils.getResId("chat_list_adapter_item_text_avatar", "id"))?.visibility = View.INVISIBLE
                }
            }
            is WidgetChatListAdapterItemSystemMessage -> CompactSystemRow.make(holder.itemView)
        }
    }

    /** Posted, so the rows are made after the hooks were added or removed. */
    private fun remakeRows() {
        Utils.mainThread.post {
            for (activity in OpenActivities.all()) {
                val list = activity.findViewById<View>(listId) as? RecyclerView ?: continue
                val adapter = list.adapter ?: continue
                val place = list.layoutManager?.onSaveInstanceState()
                // Drops every row, also the ones kept for reuse.
                list.adapter = adapter
                list.recycledViewPool.clear()
                if (place != null) list.layoutManager?.onRestoreInstanceState(place)
            }
        }
    }
}
