package com.github.yutaplug.fixes.layout

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors

/**
 * Makes a list that a plugin put among the settings look like the rows around it on their card: with a line between its
 * rows, and their text as close to the icons. Vendicated's DedicatedPluginSettings lists the plugins this way.
 *
 * [gap] is the space between a row's icon and text, and [textStart] where the text starts, both in pixels.
 */
internal class CardList private constructor(context: Context, private val gap: Int, textStart: Int) :
    RecyclerView.ItemDecoration(),
    RecyclerView.OnChildAttachStateChangeListener {
    private val paint = Paint().apply { color = ModernColors.line(context) }
    private val lineStart = textStart.toFloat()
    private val lineHeight = Math.max(1, ThemeUi.dp(context, 1) / 2)

    /** The rows' own space there, the same in each, or -1 while none was seen. */
    private var gapBefore = -1

    override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val last = (parent.adapter?.itemCount ?: return) - 1
        val rtl = parent.layoutDirection == View.LAYOUT_DIRECTION_RTL
        var i = 0
        while (i < parent.childCount) {
            val row = parent.getChildAt(i++)
            val position = parent.getChildAdapterPosition(row)
            if (position < 0 || position == last) continue
            canvas.drawRect(
                if (rtl) row.left.toFloat() else row.left + lineStart,
                (row.bottom - lineHeight).toFloat(),
                if (rtl) row.right - lineStart else row.right.toFloat(),
                row.bottom.toFloat(),
                paint,
            )
        }
    }

    /** Before the row is measured. */
    override fun onChildViewAttachedToWindow(view: View) {
        val label = labelOf(view) ?: return
        if (gapBefore < 0) gapBefore = label.compoundDrawablePadding
        if (label.compoundDrawablePadding != gap) label.compoundDrawablePadding = gap
    }

    override fun onChildViewDetachedFromWindow(view: View) {}

    private fun labelOf(row: View): TextView? = row as? TextView ?: (row as? ViewGroup)?.getChildAt(0) as? TextView

    companion object {
        fun dress(list: RecyclerView, gap: Int, textStart: Int) {
            if (of(list) != null) return
            val look = CardList(list.context, gap, textStart)
            list.addItemDecoration(look)
            list.addOnChildAttachStateChangeListener(look)
            var i = 0
            while (i < list.childCount) look.onChildViewAttachedToWindow(list.getChildAt(i++))
        }

        fun undo(list: RecyclerView) {
            val look = of(list) ?: return
            list.removeItemDecoration(look)
            list.removeOnChildAttachStateChangeListener(look)
            if (look.gapBefore < 0) return
            var i = 0
            while (i < list.childCount) look.labelOf(list.getChildAt(i++))?.compoundDrawablePadding = look.gapBefore
            // Rows kept for later still have this one's.
            list.recycledViewPool.clear()
        }

        private fun of(list: RecyclerView): CardList? {
            var i = 0
            while (i < list.itemDecorationCount) (list.getItemDecorationAt(i++) as? CardList)?.let { return it }
            return null
        }
    }
}
