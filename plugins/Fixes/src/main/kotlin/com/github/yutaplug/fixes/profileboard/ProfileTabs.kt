package com.github.yutaplug.fixes.profileboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.aliucord.Utils
import com.discord.views.segmentedcontrol.CardSegment
import com.discord.views.segmentedcontrol.SegmentedControlContainer
import com.github.yutaplug.fixes.SegmentedTabs
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.lytefast.flexinput.R

/** A profile's tabs, in one of two looks. Every tab is always there, hidden or not, so its number stays its own. */
internal interface ProfileTabs {
    val view: View

    /** Told which tab was tapped. */
    var onPick: (Int) -> Unit

    fun show(tab: Int, shown: Boolean)

    /** Marks [tab] as the open one. */
    fun mark(tab: Int)

    /** Fits them to the color of the profile's cards. Marking a tab may undo it, so it's done again after that. */
    fun paint(card: Int)
}

/** Discord 126.21's own tabs, a box with the open one lit up in it, in the profile's colors. */
internal class BoxTabs private constructor(private val tabs: SegmentedControlContainer) : ProfileTabs {
    override val view: View = FrameLayout(tabs.context).apply {
        val side = ThemeUi.dp(context, 16)
        setPadding(side, ThemeUi.dp(context, 12), side, ThemeUi.dp(context, 4))
        addView(tabs, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    override var onPick: (Int) -> Unit = {}
    private var open = 0

    init {
        tabs.a(0)
        tabs.setOnSegmentSelectedChangeListener { onPick(it) }
    }

    override fun show(tab: Int, shown: Boolean) {
        val segment = tabs.getChildAt(tab) ?: return
        val visibility = if (shown) View.VISIBLE else View.GONE
        if (segment.visibility != visibility) segment.visibility = visibility
    }

    override fun mark(tab: Int) {
        open = tab
        if (tab < tabs.childCount) tabs.setSelectedIndex(tab)
    }

    /**
     * The box is the card color, the open tab a lighter (or, on a light color, darker) shade of it, and the titles
     * white or dark to stay readable. Profile cards are often see-through over the profile's gradient; the shade
     * keeps that, so the color shows.
     */
    override fun paint(card: Int) {
        val light = Color.alpha(card) > 0xCC && ColorUtils.calculateLuminance(card) > 0.5
        tabs.backgroundTintList = ColorStateList.valueOf(card)
        val lit = ColorUtils.compositeColors(if (light) 0x26000000 else 0x33FFFFFF, card)
        val textOn = if (light) 0xFF060607.toInt() else Color.WHITE
        val textOff = if (light) 0x99060607.toInt() else 0x99FFFFFF.toInt()
        var i = 0
        while (i < tabs.childCount) {
            val on = i == open
            val segment = tabs.getChildAt(i++) as? CardSegment ?: continue
            segment.setCardBackgroundColor(if (on) lit else Color.TRANSPARENT)
            segment.findViewById<TextView>(Utils.getResId("card_segment_text", "id"))?.setTextColor(if (on) textOn else textOff)
        }
    }

    companion object {
        /** Null when Discord's tabs can't be made. */
        fun make(context: Context, titles: List<String>): BoxTabs? = SegmentedTabs.make(context, titles)?.let { BoxTabs(it) }
    }
}

/** Newer Discord's tabs: only their titles, with a line under the open one, over a thin one under them all. */
@SuppressLint("ViewConstructor")
internal class LineTabs(
    context: Context,
    titles: List<String>,
    /** Larger ones that start at the side and only take the room they need, as on newer Discord's channel pages. */
    private val packed: Boolean = false,
) : LinearLayout(context),
    ProfileTabs {
    override val view: View get() = this
    override var onPick: (Int) -> Unit = {}

    private class Tab(val column: View, val title: TextView, val line: View)

    private val row = LinearLayout(context)
    private val tabs = ArrayList<Tab>()
    private var open = 0

    /** Over a profile's own colors, blurple could be unreadable. */
    private var ownColors = false

    init {
        orientation = VERTICAL
        val side = ThemeUi.dp(context, 16)
        // Then the line under them goes from side to side.
        (if (packed) row else this).setPadding(side, ThemeUi.dp(context, 4), side, 0)
        for (title in titles) add(title)
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val under = View(context)
        under.setBackgroundColor(ModernColors.line(context))
        addView(under, LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, ThemeUi.dp(context, 1))))
        color()
    }

    private fun add(text: String) {
        val title = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
        title.text = text
        title.textSize = if (packed) 16f else 14f
        title.maxLines = 1
        title.gravity = Gravity.CENTER
        val ends = ThemeUi.dp(context, 12)
        title.setPadding(0, ends, 0, ends)
        val line = View(context)
        val column = LinearLayout(context)
        column.orientation = VERTICAL
        // A packed column gets its width from the title: with nothing in it but what fills it, it would take all there is.
        val width = if (packed) LayoutParams.WRAP_CONTENT else LayoutParams.MATCH_PARENT
        column.addView(title, LayoutParams(width, LayoutParams.WRAP_CONTENT))
        val inset = if (packed) 0 else ThemeUi.dp(context, 12)
        column.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 3)).apply { setMargins(inset, 0, inset, 0) })
        // Each as wide as its title, and the same bit of what's left.
        val share = if (packed) 0f else 1f
        row.addView(
            column,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, share).apply { if (packed) marginEnd = ThemeUi.dp(context, 24) },
        )
        val number = tabs.size
        column.setOnClickListener { onPick(number) }
        tabs.add(Tab(column, title, line))
    }

    override fun show(tab: Int, shown: Boolean) {
        val visibility = if (shown) View.VISIBLE else View.GONE
        val column = tabs[tab].column
        if (column.visibility != visibility) column.visibility = visibility
    }

    override fun mark(tab: Int) {
        if (open == tab) return
        open = tab
        color()
    }

    override fun paint(card: Int) {
        // Only cards over a profile's colors are see-through.
        val own = Color.alpha(card) < 0xFF
        if (own == ownColors) return
        ownColors = own
        color()
    }

    private fun color() {
        val on = if (ownColors) ModernColors.strong(context) else ModernColors.accent(context)
        val off = ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY)
        val round = ThemeUi.dp(context, 3).toFloat()
        for ((number, tab) in tabs.withIndex()) {
            val picked = number == open
            tab.title.setTextColor(if (picked) on else off)
            tab.column.isSelected = picked
            tab.line.visibility = if (picked) View.VISIBLE else View.INVISIBLE
            if (!picked) continue
            tab.line.background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(round, round, round, round, 0f, 0f, 0f, 0f)
                setColor(on)
            }
        }
    }
}
