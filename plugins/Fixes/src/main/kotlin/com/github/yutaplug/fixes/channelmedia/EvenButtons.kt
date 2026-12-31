package com.github.yutaplug.fixes.channelmedia

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.github.yutaplug.fixes.ThemeUi

/**
 * Spaces the buttons above the member list evenly once Media is one of them. Five of the same width are too narrow for
 * "Notifications", so a button whose text needs more reaches into the free room of the ones next to it, and every icon
 * stays in the middle of its own fifth. Where the texts would touch (other languages, large text), each button gets the
 * width of its text and an equal part of what's left instead.
 */
internal object EvenButtons {
    /** The least room between two texts, in dp. */
    private const val GAP = 4

    /** Places the buttons that are shown now. The row has to know its width: before its first layout nothing happens. */
    fun place(row: LinearLayout) {
        val room = row.width - row.paddingLeft - row.paddingRight
        if (room <= 0) return
        val buttons = ArrayList<TextView>(row.childCount)
        var i = 0
        while (i < row.childCount) {
            val button = row.getChildAt(i++) as? TextView ?: continue
            if (button.visibility != View.GONE) buttons.add(button)
        }
        if (buttons.isEmpty()) return

        val share = room / buttons.size
        val needs = IntArray(buttons.size)
        i = 0
        while (i < needs.size) {
            needs[i] = widthOf(buttons[i])
            i++
        }
        val even = fits(needs, share, ThemeUi.dp(row.context, GAP))
        i = 0
        while (i < needs.size) {
            // LinearLayout adds the same part of what's left to each: this much more than its share, taken back by the margins.
            val reach = if (even) Math.max(0, (needs[i] - share + 1) / 2) else 0
            set(buttons[i], if (even) 2 * reach else ViewGroup.LayoutParams.WRAP_CONTENT, -reach)
            i++
        }
    }

    /** Gives the buttons back the widths they have in Discord's layout. */
    fun reset(row: LinearLayout) {
        var i = 0
        while (i < row.childCount) (row.getChildAt(i++) as? TextView)?.let { set(it, ViewGroup.LayoutParams.MATCH_PARENT, 0) }
    }

    private fun fits(needs: IntArray, share: Int, gap: Int): Boolean {
        // Nothing to reach into past the row's ends.
        if (needs[0] > share || needs[needs.size - 1] > share) return false
        var i = 1
        while (i < needs.size) {
            if (needs[i - 1] + needs[i] + 2 * gap > 2 * share) return false
            i++
        }
        return true
    }

    private fun widthOf(button: TextView): Int {
        val text = button.text ?: return 0
        val shown = button.transformationMethod?.getTransformation(text, button) ?: text
        val width = Math.ceil(button.paint.measureText(shown, 0, shown.length).toDouble()).toInt()
        return width + button.paddingLeft + button.paddingRight + 2
    }

    private fun set(button: TextView, width: Int, margin: Int) {
        // Material's own least width would win over what's set here.
        if (button.minWidth > 0) button.minWidth = 0
        if (button.minimumWidth > 0) button.minimumWidth = 0
        val params = button.layoutParams as? LinearLayout.LayoutParams ?: return
        if (params.width == width && params.leftMargin == margin && params.rightMargin == margin) return
        params.width = width
        params.leftMargin = margin
        params.rightMargin = margin
        params.marginStart = margin
        params.marginEnd = margin
        button.layoutParams = params
    }
}
