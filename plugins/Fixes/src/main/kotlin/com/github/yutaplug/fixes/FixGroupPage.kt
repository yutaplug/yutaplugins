package com.github.yutaplug.fixes

import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import com.aliucord.fragments.SettingsPage
import com.github.yutaplug.fixes.channellist.ChannelListParts

/**
 * A [FixGroup]'s fixes, each with its switch and its own rows ([FixRows]), the way the settings tabs list them. Run by
 * Aliucord's proxy like every settings page, so it keeps its own open flag and shows dialogs on the activity.
 */
internal class FixGroupPage(private val plugin: Fixes, private val group: FixGroup) : SettingsPage() {
    private var pageOpen = false
    private lateinit var list: LinearLayout

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        pageOpen = true
        setActionBarTitle(group.title)
        setActionBarSubtitle("Fixes")
        val context = linearLayout.context
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        linearLayout.setPadding(0, 0, 0, ThemeUi.dp(context, 16))
        list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(list)
        draw()
    }

    override fun onDestroyView() {
        pageOpen = false
        super.onDestroyView()
    }

    private fun draw() {
        if (!pageOpen) return
        list.removeAllViews()
        val rows = FixRows(
            plugin,
            list,
            { ChannelListParts.activityOf(list.context)?.supportFragmentManager },
            { draw() },
        )
        rows.subtext(group.explanation)
        for (fix in plugin.fixes.filter { it.isListedIn(group) }.sortedWith(FixAges.order(plugin.newestFirst))) rows.addFix(fix)
    }
}
