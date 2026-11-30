package com.github.yutaplug.fixes.channellist

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemPrivate
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi

/**
 * Pinned DMs, like newer Discord: "Pin DM" / "Unpin DM" in the sheet that opens when you hold a DM, pinned DMs at the
 * top of the DM list with a pin by their name. They're kept as favorited DMs in your account's settings, the same
 * as the official apps, so pins sync both ways.
 */
internal class DmPinsFix :
    Fix(
        "DMPins",
        "Pinned DMs",
        "Pin DMs to the top of the DM list from the sheet that opens when you hold one. Pins are saved to your " +
            "account, like on newer Discord.",
    ) {
    private val rowId = View.generateViewId()
    private val pinTag = "fixes.dmPin"

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsListItemChannelActions::class.java.getDeclaredMethod("configureUI", WidgetChannelsListItemChannelActions.Model::class.java),
            Hook { call ->
                val sheet = call.thisObject as WidgetChannelsListItemChannelActions
                val channel = (call.args[0] as WidgetChannelsListItemChannelActions.Model).channel
                val row = ChannelListParts.sheetRow(sheet, rowId, Utils.getResId("text_action_mark_as_read", "id")) ?: return@Hook
                if (channel.i() != 0L || (channel.D() != DM && channel.D() != GROUP_DM)) {
                    row.visibility = View.GONE
                    return@Hook
                }
                row.visibility = View.VISIBLE
                val pinned = ChannelListParts.isFavorited(0L, channel.k())
                ChannelListParts.label(row, if (pinned) "Unpin DM" else "Pin DM", "ic_pin_24dp")
                row.setOnClickListener {
                    sheet.dismiss()
                    ChannelListParts.setFavorited(Utils.appContext, 0L, channel.k(), !pinned) { error ->
                        if (error != null) Utils.showToast("Couldn't ${if (pinned) "unpin" else "pin"} the DM: $error")
                    }
                }
            },
        )

        ChannelListParts.watchList(patcher)
        // Pinned DMs first, each group keeping Discord's order (most recent first).
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            PreHook { call ->
                val model = call.args[0] as WidgetChannelListModel
                if (model.isGuildSelected) return@PreHook
                val items = model.items
                val pinned = ArrayList<ChannelListItem>()
                val rest = ArrayList<ChannelListItem>()
                for (item in items) {
                    if (item is ChannelListItemPrivate && ChannelListParts.isFavorited(0L, item.channel.k())) pinned.add(item) else rest.add(item)
                }
                if (pinned.isEmpty()) return@PreHook
                // Anything above the DMs (like the friends row) stays above them.
                var firstDm = 0
                while (firstDm < rest.size && rest[firstDm] !is ChannelListItemPrivate) firstDm++
                val sorted = ArrayList<ChannelListItem>(items.size)
                sorted.addAll(rest.subList(0, firstDm))
                sorted.addAll(pinned)
                sorted.addAll(rest.subList(firstDm, rest.size))
                call.args[0] = ChannelListParts.withItems(model, sorted)
            },
        )

        // A pin by pinned DMs' names.
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelPrivate::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChannelListItem::class.java),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemPrivate ?: return@Hook
                val row = (call.thisObject as WidgetChannelsListAdapter.ItemChannelPrivate).itemView
                val name = row.findViewById<TextView>(Utils.getResId("channels_list_item_private_name", "id")) ?: return@Hook
                val line = name.parent as? LinearLayout ?: return@Hook
                val pinned = ChannelListParts.isFavorited(0L, item.channel.k())
                var pin = line.findViewWithTag<ImageView>(pinTag)
                if (pin == null) {
                    if (!pinned) return@Hook
                    val size = ThemeUi.dp(row.context, 14)
                    pin = ImageView(row.context).apply {
                        tag = pinTag
                        setImageResource(Utils.getResId("ic_pin_24dp", "drawable"))
                        contentDescription = "Pinned"
                    }
                    line.addView(pin, LinearLayout.LayoutParams(size, size).apply { marginStart = ThemeUi.dp(row.context, 4) })
                }
                pin.visibility = if (pinned) View.VISIBLE else View.GONE
                // The name's own color (dimmer for muted DMs).
                pin.setColorFilter(name.currentTextColor)
            },
        )
    }

    override fun stop(context: Context) {}

    private companion object {
        const val DM = 1
        const val GROUP_DM = 3
    }
}
