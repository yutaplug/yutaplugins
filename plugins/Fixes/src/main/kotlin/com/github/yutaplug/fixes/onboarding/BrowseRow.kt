package com.github.yutaplug.fixes.onboarding

import android.util.TypedValue
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlist.ModernListFix

/** The Browse Channels or Channels & Roles row of a server's channel list. */
internal data class BrowseItem(val guildId: Long, val label: String) : ChannelListItem {
    override fun getKey(): String = "fixes_browse_channels"

    override fun getType(): Int = TYPE

    companion object {
        /** Discord's own types end at 22. */
        const val TYPE = 7301
    }
}

/** Draws [BrowseItem] as a copy of the list's Events row. */
internal class BrowseRow(adapter: WidgetChannelsListAdapter) :
    WidgetChannelsListAdapter.Item(Utils.getResId("widget_channels_list_item_guild_scheduled_events", "layout"), adapter) {
    private val label: TextView = itemView.findViewById(Utils.getResId("channels_list_item_guild_scheduled_event_label", "id"))

    init {
        val context = itemView.context
        itemView.findViewById<View>(Utils.getResId("channels_list_item_guild_scheduled_event_count", "id")).visibility = View.GONE
        val color = ThemeUi.color(context, "colorChannelDefault", 0xFF8E9297.toInt())
        val fix = OnboardingFix.current
        // The old icon while Newer icons is off, like the rest of the list.
        val icon = if (fix?.plugin?.hasNewIcons() == false) {
            PickRow.discordIcon(context, "ic_channels_24dp", color)
        } else {
            PickRow.ownIcon(fix?.resources, "ic_browse_channels", color)
        }
        icon?.let {
            itemView.findViewById<ImageView>(Utils.getResId("channels_list_item_guild_scheduled_event_icon", "id")).setImageDrawable(it)
        }
        val highlight = TypedValue()
        if (context.theme.resolveAttribute(Utils.getResId("drawable_overlay_channels", "attr"), highlight, true)) {
            // A new background can bring its own padding.
            val top = itemView.paddingTop
            val bottom = itemView.paddingBottom
            itemView.background = ContextCompat.getDrawable(context, highlight.resourceId)
            itemView.setPadding(0, top, 0, bottom)
        }
        ModernListFix.padRow(itemView)
    }

    override fun onConfigure(position: Int, item: ChannelListItem) {
        super.onConfigure(position, item)
        if (item !is BrowseItem) return
        label.text = item.label
        itemView.setOnClickListener { Utils.openPageWithProxy(it.context, ChannelsPage(item.guildId)) }
    }
}
