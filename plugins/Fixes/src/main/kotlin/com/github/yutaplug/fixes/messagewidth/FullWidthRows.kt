package com.github.yutaplug.fixes.messagewidth

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemSticker
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.StickerEntry
import com.github.yutaplug.fixes.Fix
import java.util.WeakHashMap

/**
 * 126.21 makes chat rows with only an embed or a sticker as narrow as their content, so beside them you tap the
 * chat behind instead of the message: no long-press menu there. Like other messages (and newer Discord), these
 * rows now take the chat's full width, with the embed card or sticker still on the left.
 *
 * Every row it changes is remembered with its original layout, which is put back when the fix is turned off.
 */
internal class FullWidthRows :
    Fix(
        "MessageWidthFix",
        "Message width",
        "Lets you long-press beside embeds and stickers like other messages, by giving those rows the full chat width.",
    ) {
    /** A row's layout before this fix: plain numbers only, so the map never keeps a view alive. */
    private class Original(val width: Int, val marginStart: Int, val childWidth: Int, val childMargin: Int, val bias: Float)

    private val changed = WeakHashMap<View, Original>()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemEmbed::class.java,
            "onConfigure",
            arrayOf(Int::class.javaPrimitiveType!!, ChatListEntry::class.java),
            Hook { call -> widenEmbed((call.thisObject as WidgetChatListAdapterItemEmbed).itemView) },
        )
        patcher.patch(
            WidgetChatListAdapterItemSticker::class.java,
            "onConfigure",
            arrayOf(Int::class.javaPrimitiveType!!, ChatListEntry::class.java),
            Hook { call ->
                val item = call.thisObject as WidgetChatListAdapterItemSticker
                widenSticker(item.itemView)
                // The wider row gets the message's taps, as the sticker had them.
                val entry = call.args[1] as? StickerEntry ?: return@Hook
                val handler = item.adapter.eventHandler
                item.itemView.setOnLongClickListener {
                    handler.onMessageLongClicked(entry.message, "", entry.message.hasThread())
                    true
                }
                item.itemView.setOnClickListener { handler.onMessageClicked(entry.message, entry.message.hasThread()) }
            },
        )
    }

    override fun stop(context: Context) {
        patcher.unpatchAll()
        Utils.mainThread.post {
            for ((row, original) in ArrayList(changed.entries)) restore(row, original)
            changed.clear()
        }
    }

    private fun widenEmbed(row: View) {
        val place = row.layoutParams as? RecyclerView.LayoutParams ?: return
        val card = row.findViewById<View>(id("chat_list_item_embed_container_card"))
        val cardParams = card?.layoutParams as? ConstraintLayout.LayoutParams
        remember(row, place, cardParams?.width ?: 0, 0, cardParams?.horizontalBias ?: 0.5f)
        place.width = RecyclerView.LayoutParams.MATCH_PARENT
        if (card != null && cardParams != null) {
            // As wide as its content, at most the row, on the left.
            cardParams.width = ConstraintLayout.LayoutParams.WRAP_CONTENT
            cardParams.constrainedWidth = true
            cardParams.horizontalBias = 0f
            card.layoutParams = cardParams
        }
        row.layoutParams = place
    }

    private fun widenSticker(row: View) {
        val place = row.layoutParams as? RecyclerView.LayoutParams ?: return
        val sticker = row.findViewById<View>(id("chat_list_adapter_item_sticker"))
        val stickerParams = sticker?.layoutParams as? FrameLayout.LayoutParams
        remember(row, place, stickerParams?.width ?: 0, stickerParams?.marginStart ?: 0, 0f)
        // The row's start margin (the avatar column) moves onto the sticker, so the row starts at the edge.
        val indent = place.marginStart
        if (indent != 0 && sticker != null && stickerParams != null) {
            stickerParams.marginStart = indent
            sticker.layoutParams = stickerParams
        }
        place.marginStart = 0
        place.width = RecyclerView.LayoutParams.MATCH_PARENT
        row.layoutParams = place
    }

    private fun remember(row: View, place: RecyclerView.LayoutParams, childWidth: Int, childMargin: Int, bias: Float) {
        if (!changed.containsKey(row)) changed[row] = Original(place.width, place.marginStart, childWidth, childMargin, bias)
    }

    private fun restore(row: View, original: Original) {
        val place = row.layoutParams as? RecyclerView.LayoutParams ?: return
        place.width = original.width
        place.marginStart = original.marginStart
        row.findViewById<View>(id("chat_list_item_embed_container_card"))?.let { card ->
            (card.layoutParams as? ConstraintLayout.LayoutParams)?.let {
                it.width = original.childWidth
                it.horizontalBias = original.bias
                it.constrainedWidth = false
                card.layoutParams = it
            }
        }
        row.findViewById<View>(id("chat_list_adapter_item_sticker"))?.let { sticker ->
            (sticker.layoutParams as? FrameLayout.LayoutParams)?.let {
                it.marginStart = original.childMargin
                sticker.layoutParams = it
            }
            // 126.21 only handles taps on the sticker itself.
            row.setOnClickListener(null)
            row.setOnLongClickListener(null)
            row.isClickable = false
            row.isLongClickable = false
        }
        row.layoutParams = place
    }

    private fun id(name: String) = Utils.getResId(name, "id")
}
