package com.github.yutaplug.fixes.pickericons

import android.content.Context
import android.view.MotionEvent
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.input.emoji.WidgetEmojiPicker
import com.discord.widgets.chat.input.sticker.WidgetStickerPicker
import com.github.yutaplug.fixes.Fix

/**
 * The emoji and sticker pickers' sheets can be dragged down to close, from anywhere but the emojis or stickers
 * themselves. The sheet takes any touch that moves a few dp up or down, however far it went sideways, so a slightly
 * slanted swipe on the row of server icons dragged the sheet, and a quick one closed it. A touch that starts on that
 * row now stays with it.
 */
internal class PickerIconBarFix :
    Fix(
        "PickerIconBar",
        "Emoji and sticker server icons",
        "Scrolling the row of server icons at the bottom of the emoji and sticker pickers no longer closes the picker " +
            "when your swipe is a bit slanted.",
    ) {
    @Volatile
    private var running = false

    /** One for every row: it keeps nothing about them, so it can stay on rows that outlive the fix. */
    private val keepTouch = object : RecyclerView.OnItemTouchListener {
        override fun onInterceptTouchEvent(row: RecyclerView, event: MotionEvent): Boolean {
            // Lasts until the finger lifts: Android clears it on the next touch.
            if (running && event.actionMasked == MotionEvent.ACTION_DOWN) row.parent?.requestDisallowInterceptTouchEvent(true)
            return false
        }

        override fun onTouchEvent(row: RecyclerView, event: MotionEvent) {}

        override fun onRequestDisallowInterceptTouchEvent(disallow: Boolean) {}
    }

    override fun start(context: Context) {
        running = true
        watch(WidgetEmojiPicker::class.java, "emoji_picker_category_recycler")
        watch(WidgetStickerPicker::class.java, "sticker_picker_category_recycler")
    }

    /** On each resume too, so a picker that was already there gets it when the fix is turned on in the settings. */
    private fun watch(picker: Class<out Fragment>, rowId: String) {
        val id = Utils.getResId(rowId, "id")
        patcher.patch(
            picker.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                val row = (call.thisObject as Fragment).view?.findViewById<RecyclerView>(id) ?: return@Hook
                row.removeOnItemTouchListener(keepTouch)
                row.addOnItemTouchListener(keepTouch)
            },
        )
    }

    override fun stop(context: Context) {
        running = false
    }
}
