package com.github.yutaplug.fixes

import android.content.Context
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.discord.views.segmentedcontrol.CardSegment
import com.discord.views.segmentedcontrol.SegmentedControlContainer

/**
 * Discord's own tabs (a segmented control), taken from the emoji picker, for Fixes' pages: the Fixes settings'
 * categories and the Plugins page's filter.
 */
internal object SegmentedTabs {
    /**
     * Tabs titled [titles]. The picker has three; more are its last tab taken from another copy, so they look the
     * same. Null if Discord's layout couldn't be used.
     */
    fun make(context: Context, titles: List<String>): SegmentedControlContainer? =
        try {
            val discordIds = listOf("expression_tray_emoji_card", "expression_tray_gif_card", "expression_tray_sticker_card")
                .map { Utils.getResId(it, "id") }
            val tabs = trayTabs(context)
            // Other plugins add their own tabs to the emoji picker (like a Media one), which would show up here too
            // and do nothing: keep only Discord's own.
            var c = tabs.childCount - 1
            while (c >= 0) {
                val child = tabs.getChildAt(c)
                if (child !is CardSegment || !discordIds.contains(child.id)) tabs.removeViewAt(c)
                c--
            }
            while (tabs.childCount < titles.size) {
                val extra = trayTabs(context)
                val segment = extra.findViewById<View>(discordIds[2]) ?: extra.getChildAt(extra.childCount - 1)
                extra.removeView(segment)
                tabs.addView(segment)
            }
            while (tabs.childCount > titles.size) tabs.removeViewAt(tabs.childCount - 1)
            val ours = ArrayList<View>()
            var i = 0
            while (i < tabs.childCount) {
                val segment = tabs.getChildAt(i) as CardSegment
                segment.setText(titles[i])
                segment.contentDescription = titles[i]
                fitOnOneLine(segment)
                ours.add(segment)
                i++
            }
            // And any added later, once it's on screen.
            tabs.setOnHierarchyChangeListener(
                object : ViewGroup.OnHierarchyChangeListener {
                    override fun onChildViewAdded(parent: View, child: View) {
                        if (!ours.contains(child)) parent.post { (parent as ViewGroup).removeView(child) }
                    }

                    override fun onChildViewRemoved(parent: View, child: View) {}
                },
            )
            tabs
        } catch (e: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not make the tabs", e)
            null
        }

    /**
     * Keeps a tab's title on one line: Discord's segment wraps its text, so on narrow screens or with a large font
     * "Backports" broke in two. The text fills the segment (evenly padded) and shrinks to fit when it must.
     */
    private fun fitOnOneLine(segment: CardSegment) {
        val text = segment.findViewById<TextView>(Utils.getResId("card_segment_text", "id")) ?: return
        val row = text.parent as? LinearLayout ?: return
        val side = ThemeUi.dp(segment.context, 4)
        row.setPaddingRelative(side, row.paddingTop, side, row.paddingBottom)
        row.layoutParams = row.layoutParams?.apply { width = ViewGroup.LayoutParams.MATCH_PARENT }
        text.setPaddingRelative(0, text.paddingTop, 0, text.paddingBottom)
        text.layoutParams = (text.layoutParams as LinearLayout.LayoutParams).apply {
            width = 0
            weight = 1f
        }
        text.gravity = android.view.Gravity.CENTER
        text.maxLines = 1
        text.ellipsize = null
        val largest = text.textSize.toInt()
        val smallest = Math.min(largest, ThemeUi.dp(segment.context, 9))
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            text,
            smallest,
            Math.max(largest, smallest + 1),
            1,
            TypedValue.COMPLEX_UNIT_PX,
        )
    }

    /** The emoji picker's segmented control, out of its layout. */
    private fun trayTabs(context: Context): SegmentedControlContainer {
        val tray = LayoutInflater.from(context).inflate(Utils.getResId("widget_expression_tray", "layout"), null, false)
        val tabs = tray.findViewById<SegmentedControlContainer>(Utils.getResId("expression_tray_segmented_control", "id"))
        (tabs.parent as ViewGroup).removeView(tabs)
        return tabs
    }
}
