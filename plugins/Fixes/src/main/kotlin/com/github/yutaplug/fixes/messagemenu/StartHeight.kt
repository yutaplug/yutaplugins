package com.github.yutaplug.fixes.messagemenu

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import com.discord.widgets.chat.list.actions.WidgetChatListActions

/** Opens one message menu just high enough for a number of its rows. Kept with the menu, whose rows can change. */
internal class StartHeight(private val menu: WidgetChatListActions, private val list: LinearLayout) : View.OnLayoutChangeListener {
    /** The last row to show at first. */
    private var last: View? = null

    /** Shows [count] rows at first, or all when there are fewer. */
    fun show(count: Int) {
        var row: View? = null
        var left = count
        var i = 0
        while (i < list.childCount && left > 0) {
            val child = list.getChildAt(i++)
            if (child is RecyclerView || child.visibility != View.VISIBLE) continue
            row = child
            left--
        }
        if (row === last) return
        last?.removeOnLayoutChangeListener(this)
        last = row
        row?.addOnLayoutChangeListener(this)
        row?.requestLayout()
    }

    override fun onLayoutChange(row: View, l: Int, top: Int, r: Int, bottom: Int, ol: Int, oldTop: Int, or: Int, oldBottom: Int) {
        if (bottom > top) menu.updatePeekHeightPx(list.top + bottom + underSystemBar())
    }

    /** How much of the menu's bottom is behind Android's navigation bar. */
    private fun underSystemBar(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return 0
        val area = (menu.view?.parent as? ViewGroup)?.parent as? View ?: return 0
        @Suppress("DEPRECATION")
        val bar = area.rootWindowInsets?.stableInsetBottom ?: return 0
        val place = IntArray(2)
        area.getLocationInWindow(place)
        return Math.max(0, place[1] + area.height - (area.rootView.height - bar))
    }
}
