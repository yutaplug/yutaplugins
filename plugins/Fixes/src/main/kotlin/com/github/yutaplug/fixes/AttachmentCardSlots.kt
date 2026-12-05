package com.github.yutaplug.fixes

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * Room under a file attachment's card contents (`chat_list_item_attachment_card`) for fixes that add something
 * there, like text file previews and the audio player. The card holds one layout; the first time, it's moved into a
 * column, and each fix's view (a "slot", found by its tag) goes under it. Rows are reused, so later calls find the
 * column and the slot again. Fixes must share this: wrapping the card each on their own would nest the wrappers.
 */
internal object AttachmentCardSlots {
    private const val COLUMN_TAG = "fixes.attachmentCardColumn"

    /**
     * The view tagged [tag] under [card]'s contents, made by [create] (with its layout params) the first time.
     *
     * A slot that isn't a [T] is replaced: after Fixes is updated or reloaded without restarting the app, chat rows
     * still hold views made by the previous load, whose classes have the same names but another class loader, so
     * casting one to this load's class throws (`PreviewBox cannot be cast to PreviewBox`).
     */
    inline fun <reified T : View> slot(card: ViewGroup, tag: String, create: () -> T): T? {
        val column = column(card) ?: return null
        var i = 1
        while (i < column.childCount) {
            val child = column.getChildAt(i)
            if (child.tag == tag) {
                if (child is T) return child
                column.removeViewAt(i)
                break
            }
            i++
        }
        val view = create()
        view.tag = tag
        column.addView(view)
        return view
    }

    @PublishedApi
    internal fun column(card: ViewGroup): LinearLayout? {
        val first = card.getChildAt(0) ?: return null
        if (first.tag == COLUMN_TAG) return first as? LinearLayout
        val column = LinearLayout(card.context).apply {
            orientation = LinearLayout.VERTICAL
            tag = COLUMN_TAG
        }
        val params = first.layoutParams
        card.removeView(first)
        column.addView(first, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(column, 0, params)
        return column
    }
}
