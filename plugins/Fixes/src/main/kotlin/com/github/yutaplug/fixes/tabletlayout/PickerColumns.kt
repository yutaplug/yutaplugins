package com.github.yutaplug.fixes.tabletlayout

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.utilities.dimen.DimenUtils
import com.discord.widgets.chat.input.ExpressionPickerItemDecoration
import com.discord.widgets.chat.input.emoji.WidgetEmojiAdapter
import com.discord.widgets.chat.input.expression.WidgetExpressionPickerAdapter
import com.discord.widgets.chat.input.gifpicker.GifAdapter
import com.discord.widgets.chat.input.sticker.WidgetStickerAdapter
import com.github.yutaplug.fixes.FixPatcher

/**
 * How many emojis, stickers and GIFs go next to each other. Discord counts that from the window's width, but the
 * pickers are only as wide as the chat here, so they were drawn over each other.
 */
internal object PickerColumns {
    private val emojiColumns by lazy { columnsOf(WidgetEmojiAdapter::class.java) }
    private val stickerColumns by lazy { columnsOf(WidgetStickerAdapter::class.java) }

    private fun columnsOf(type: Class<*>) = type.getDeclaredField("numColumns").apply { isAccessible = true }

    /** Each of these runs once when a picker is made. */
    fun patch(patcher: FixPatcher) {
        patcher.patch(
            WidgetExpressionPickerAdapter::class.java.getDeclaredMethod("onAttachedToRecyclerView", RecyclerView::class.java),
            Hook { call ->
                (call.args[0] as RecyclerView).addOnLayoutChangeListener(Recount(call.thisObject as WidgetExpressionPickerAdapter))
            },
        )
        val gifs = Class.forName("com.discord.widgets.chat.input.gifpicker.GifAdapter\$Companion")
        patcher.patch(
            gifs.getDeclaredMethod("calculateColumnCount", RecyclerView::class.java),
            Hook { call ->
                val room = roomFor(call.args[0] as View)
                if (room > 0) call.result = Math.max(2, room / DimenUtils.dpToPixels(GIF))
            },
        )
        patcher.patch(
            gifs.getDeclaredMethod("calculateColumnWidth", RecyclerView::class.java, Integer.TYPE, Integer.TYPE),
            Hook { call ->
                val list = call.args[0] as View
                val room = roomFor(list)
                if (room <= 0) return@Hook
                val columns = call.args[1] as Int
                val between = (columns - 1) * (call.args[2] as Int)
                call.result = Math.max(1, (room - list.paddingStart - list.paddingEnd - between) / columns)
            },
        )
    }

    /** The width [list] will have, from what's around it, as it isn't laid out yet. 0 when that's not known. */
    private fun roomFor(list: View): Int {
        if (!DockedPanels.isDocked) return 0
        var around = list.parent as? View
        while (around != null && around.width == 0) around = around.parent as? View
        val margins = list.layoutParams as? ViewGroup.MarginLayoutParams
        return (around ?: return 0).width - (margins?.marginStart ?: 0) - (margins?.marginEnd ?: 0)
    }

    /** Counts the columns again when the picker's width changes, like after opening the member list. Kept by its list. */
    private class Recount(private val adapter: WidgetExpressionPickerAdapter) : View.OnLayoutChangeListener {
        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
            if (r - l == or - ol || r == l || !DockedPanels.isDocked) return
            // A list can't change its columns during a layout.
            v.post { recount(v as RecyclerView, adapter) }
        }
    }

    private fun recount(list: RecyclerView, adapter: WidgetExpressionPickerAdapter) {
        val isEmojis = adapter is WidgetEmojiAdapter
        if (isEmojis && emojisPerRow != 0) return setColumns(adapter, emojisPerRow)
        val size = Utils.getResId(if (isEmojis) "chat_input_emoji_size" else "chat_input_sticker_size", "dimen")
        if (size == 0 || list.width == 0) return
        val room = list.width - list.paddingStart - list.paddingEnd
        setColumns(adapter, Math.max(1, (room / list.resources.getDimension(size)).toInt()))
    }

    /** The number picked in Modern emoji panel, or 0 for as many as fit. */
    @Volatile var emojisPerRow = 0

    /** Makes the emojis in [list] again, for a new [emojisPerRow]. */
    fun remakeEmojis(list: RecyclerView) {
        val adapter = list.adapter as? WidgetEmojiAdapter ?: return
        val grid = list.layoutManager ?: return
        // The emoji views there now have the old size, so none of them may be used again.
        list.layoutManager = null
        list.recycledViewPool.clear()
        if (emojisPerRow != 0 || DockedPanels.isDocked) {
            recount(list, adapter)
        } else {
            val size = list.resources.getDimension(Utils.getResId("chat_input_emoji_size", "dimen"))
            val companion = WidgetExpressionPickerAdapter::class.java.getDeclaredField("Companion").apply { isAccessible = true }.get(null)
            // As when Discord makes the picker.
            setColumns(adapter, (companion as WidgetExpressionPickerAdapter.Companion).calculateNumOfColumns(list, size, 8))
        }
        list.layoutManager = grid
    }

    fun setColumns(adapter: WidgetExpressionPickerAdapter, columns: Int) {
        val field = if (adapter is WidgetEmojiAdapter) emojiColumns else if (adapter is WidgetStickerAdapter) stickerColumns else return
        if (columns == adapter.numColumns) return
        val list = adapter.recycler
        // The headers read it, to be as wide as all columns.
        field.setInt(adapter, columns)
        adapter.layoutManager.spanCount = columns
        // The space below each section's last row. Discord only makes this again for new rows.
        val old = adapter.itemDecoration ?: return
        val spaces = ExpressionPickerItemDecoration(columns, adapter.headerIndices, DimenUtils.dpToPixels(8))
        list.removeItemDecoration(old)
        list.addItemDecoration(spaces)
        adapter.itemDecoration = spaces
    }

    /** How wide Discord wants a GIF to be at least, in dp. */
    private const val GIF = 160
}
