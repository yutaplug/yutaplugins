package com.github.yutaplug.fixes.modernlist

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.aliucord.Utils
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.servers.guildboost.WidgetGuildBoost
import com.github.yutaplug.fixes.ThemeUi

/** The boost bar on top of a server's channel list. */
internal data class BoostItem(
    val guildId: Long,
    val boosts: Int,
    /** The boosts the next level needs, or 0 when there's none or it isn't known. */
    val goal: Int,
    /** Whether a line closes the row; not when the next row is one. */
    val endsWithLine: Boolean,
) : ChannelListItem {
    val percent get() = if (goal > 0) Math.min(100, boosts * 100 / goal) else 0

    override fun getKey(): String = "fixes_boost_bar"

    override fun getType(): Int = TYPE

    companion object {
        /** Discord's own types end at 22; 7301 is the Browse Channels row. */
        const val TYPE = 7302
    }
}

/** Draws [BoostItem]. Built inside Discord's category row, emptied, as the list only makes rows from a layout. */
internal class BoostRow(adapter: WidgetChannelsListAdapter) :
    WidgetChannelsListAdapter.Item(Utils.getResId("widget_channels_list_item_category", "layout"), adapter) {
    private val bar = BoostBar(itemView.context)
    private val line = ServerHeader.line(itemView.context)
    private var guildId = 0L

    init {
        val root = itemView as LinearLayout
        val side = ThemeUi.dp(root.context, 16)
        root.removeAllViews()
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.NO_GRAVITY
        root.background = null
        root.setPadding(side, ThemeUi.dp(root.context, 8), side, ThemeUi.dp(root.context, 4))
        (root.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
            it.topMargin = 0
            root.layoutParams = it
        }
        bar.setOnClickListener { WidgetGuildBoost.create(it.context, guildId) }
        root.addView(bar, full(30))
        root.addView(line, full(1).apply { topMargin = ThemeUi.dp(root.context, 12) })
    }

    override fun onConfigure(position: Int, item: ChannelListItem) {
        super.onConfigure(position, item)
        if (item !is BoostItem) return
        guildId = item.guildId
        bar.show(item.boosts, item.goal, item.percent)
        line.visibility = if (item.endsWithLine) View.VISIBLE else View.GONE
    }

    private fun full(height: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(itemView.context, height))
}
