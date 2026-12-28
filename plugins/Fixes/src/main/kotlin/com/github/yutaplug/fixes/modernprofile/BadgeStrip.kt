package com.github.yutaplug.fixes.modernprofile

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.google.android.flexbox.FlexboxLayout
import com.lytefast.flexinput.R

/**
 * A profile's badges in one row, with a number for those that don't fit in it; tapping that shows them all. The badges
 * are made by Discord's own list, so what other plugins do to them (Aliucord loads their pictures) and taps still work.
 */
@SuppressLint("ViewConstructor")
internal class BadgeStrip(context: Context) : FlexboxLayout(context, null) {
    private var shown: List<Any?> = emptyList()

    init {
        flexDirection = ROW
        flexWrap = WRAP
        alignItems = CENTER
        val side = ThemeUi.dp(context, 5)
        val ends = ThemeUi.dp(context, 2)
        setPadding(side, ends, side, ends)
        background = GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 8).toFloat()
            setColor(ModernColors.button(context))
        }
        visibility = View.GONE
    }

    /** Runs each time the header is set up, which is often for the same badges. */
    fun show(adapter: RecyclerView.Adapter<RecyclerView.ViewHolder>, badges: List<Any?>) {
        if (badges == shown) return
        shown = ArrayList(badges)
        removeAllViews()
        visibility = if (badges.isEmpty()) View.GONE else View.VISIBLE
        val size = ThemeUi.dp(context, SIZE + 2 * GAP)
        val gap = ThemeUi.dp(context, GAP)
        // Discord fills its list from the bottom right, so the first badge is its last.
        var i = badges.size - 1
        while (i >= 0) {
            val holder = adapter.createViewHolder(this, 0)
            adapter.bindViewHolder(holder, i--)
            val badge = holder.itemView
            // Not a margin, which can't be tapped.
            badge.setPadding(gap, gap, gap, gap)
            if (childCount >= MOST) badge.visibility = View.GONE
            addView(badge, LayoutParams(ViewGroup.MarginLayoutParams(size, size)))
        }
        if (badges.size > MOST) addMore(badges.size - MOST)
    }

    private fun addMore(count: Int) {
        val more = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
        more.text = "+$count"
        more.contentDescription = "Show $count more badges"
        more.textSize = 13f
        more.includeFontPadding = false
        more.setTextColor(ThemeUi.color(context, "colorTextNormal", more.currentTextColor))
        val gap = ThemeUi.dp(context, GAP)
        more.setPadding(gap, gap, gap, gap)
        more.setOnClickListener {
            removeView(it)
            var i = 0
            while (i < childCount) getChildAt(i++).visibility = View.VISIBLE
        }
        addView(more, LayoutParams(ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)))
    }

    private companion object {
        /** Flexbox's values, which this version has no names for. */
        const val ROW = 0
        const val WRAP = 1
        const val CENTER = 2

        const val SIZE = 16
        const val GAP = 3
        const val MOST = 6
    }
}
