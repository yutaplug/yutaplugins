package com.github.yutaplug.fixes.modernlist

import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/** The server's name on top of the list once its [ServerHeaderRow] is scrolled away. Lives in the list's view tree. */
internal class PinnedName(private val list: RecyclerView, container: CoordinatorLayout) : RecyclerView.OnScrollListener() {
    private val height = ThemeUi.dp(list.context, 48)
    private val unreadsId = Utils.getResId("channels_list_unreads_background", "id")
    private var on = false

    private val bar = TextView(list.context, null, 0, R.i.UiKit_TextView_Semibold).apply {
        textSize = 16f
        setTextColor(ThemeUi.color(context, "colorInteractiveActive", Color.WHITE))
        setBackgroundColor(ThemeUi.color(context, "colorBackgroundSecondary", Color.DKGRAY))
        gravity = Gravity.CENTER_VERTICAL
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        val side = ThemeUi.dp(context, 16)
        setPadding(side, 0, side, 0)
        visibility = View.GONE
        setOnClickListener { list.adapter?.let { ModernListFix.openServerSheet(it) } }
    }

    init {
        // Right above the list, so under Discord's "new unreads" button.
        container.addView(
            bar,
            container.indexOfChild(list) + 1,
            CoordinatorLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height),
        )
        list.addOnScrollListener(this)
    }

    /** [name] is the open server's, or null when the list has no header (like the DMs). */
    fun setServer(name: String?) {
        on = name != null
        bar.text = name
        update()
    }

    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = update()

    private fun update() {
        val first = if (on) (list.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: 0 else 0
        val show = first > 0
        if (show == (bar.visibility == View.VISIBLE)) return
        bar.visibility = if (show) View.VISIBLE else View.GONE
        // The "new unreads" button goes under the name instead of over it.
        val unreads = (bar.parent as? View)?.findViewById<View>(unreadsId) ?: return
        val params = unreads.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        params.topMargin = ThemeUi.dp(list.context, 8) + if (show) height else 0
        unreads.layoutParams = params
    }

    fun remove() {
        on = false
        update()
        list.removeOnScrollListener(this)
        (bar.parent as? ViewGroup)?.removeView(bar)
    }
}
