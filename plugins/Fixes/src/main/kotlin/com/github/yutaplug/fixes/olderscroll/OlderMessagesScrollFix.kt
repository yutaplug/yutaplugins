package com.github.yutaplug.fixes.olderscroll

import android.content.Context
import androidx.recyclerview.widget.DiffUtil
import com.aliucord.patcher.PreHook
import com.discord.utilities.recycler.DiffKeyProvider
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.github.yutaplug.fixes.Fix
import java.lang.reflect.Field

/**
 * Scrolling up to load older messages keeps you where you were, instead of throwing you to another spot in the chat.
 *
 * A channel holds at most 200 messages: once it reaches that, loading older ones keeps only the oldest 100
 * (`StoreMessagesHolder.updateDetachedState`), so 50 rows come in at the top while the newest ones go. That's more
 * than 225 changed rows, and Discord's `DiffCreator.calculateDiffResult` then skips the diff as too expensive, so the
 * chat list redraws everything with `notifyDataSetChanged` and stays at the same row number, now another message.
 *
 * The chat's diff is worked out on a background thread (`MGRecyclerAdapterSimple$setData$1.call`); for the chat list,
 * it's always worked out here. RecyclerView then gets each removal and insertion, and the messages on screen stay put.
 */
internal class OlderMessagesScrollFix :
    Fix(
        "olderMessagesScroll",
        "Scroll position when loading older messages",
        "Scrolling up in a long chat no longer jumps you down to messages you've already read when older messages load.",
    ) {
    override fun start(context: Context) {
        val task = Class.forName("com.discord.utilities.mg_recycler.MGRecyclerAdapterSimple\$setData\$1")
        val adapterField = task.field("this\$0")
        val oldField = task.field("\$oldData")
        val newField = task.field("\$newData")
        patcher.patch(
            task.getDeclaredMethod("call"),
            PreHook { call ->
                if (adapterField.get(call.thisObject) !is WidgetChatListAdapter) return@PreHook
                val old = oldField.get(call.thisObject) as? List<*> ?: return@PreHook
                val new = newField.get(call.thisObject) as? List<*> ?: return@PreHook
                // Another channel, or a jump far away: nothing to keep in place, so Discord's own way is fine.
                if (!shareRows(old, new)) return@PreHook
                call.result = DiffUtil.calculateDiff(RowsCallback(old, new), false)
            },
        )
    }

    private fun Class<*>.field(name: String): Field = getDeclaredField(name).apply { isAccessible = true }

    /** Whether any row of [new] was already in [old] (rows are matched by Discord's own diff keys). */
    private fun shareRows(old: List<*>, new: List<*>): Boolean {
        val before = HashSet<String>(old.size * 2)
        for (row in old) (row as? DiffKeyProvider)?.key?.let { before.add(it) }
        for (row in new) {
            val key = (row as? DiffKeyProvider)?.key ?: continue
            if (before.contains(key)) return true
        }
        return false
    }

    /** The same comparison Discord's diff makes: same key is the same row, equal entries need no redraw. */
    private class RowsCallback(private val old: List<*>, private val new: List<*>) : DiffUtil.Callback() {
        override fun getOldListSize() = old.size

        override fun getNewListSize() = new.size

        override fun areItemsTheSame(oldPosition: Int, newPosition: Int): Boolean =
            (old[oldPosition] as? DiffKeyProvider)?.key == (new[newPosition] as? DiffKeyProvider)?.key

        override fun areContentsTheSame(oldPosition: Int, newPosition: Int): Boolean = old[oldPosition] == new[newPosition]
    }

    override fun stop(context: Context) {}
}
