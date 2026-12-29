package com.github.yutaplug.fixes.layout

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemCategory
import com.discord.widgets.channels.list.items.ChannelListItemStageAudienceCount
import com.discord.widgets.channels.list.items.ChannelListItemStageVoiceChannel
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.discord.widgets.channels.list.items.ChannelListItemVoiceUser
import com.discord.widgets.channels.list.items.ChannelListVocalItem
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/**
 * Fully collapsed categories: a collapsed category hides its voice and stage channels too, with the people in them,
 * which 126.21 keeps shown while anyone's talking there; by default only in muted categories ([mutedOnlyOption]).
 * The channel you're connected to stays. Optionally, a small
 * voice icon after the category's name shows that someone's in one of its hidden voice channels.
 */
internal class CollapsedCategoriesFix :
    Fix(
        "collapsedCategories",
        "Fully collapse categories",
        "Collapsed muted categories also hide their voice channels with people in them (an option does it in every " +
            "collapsed category). The channel you're in stays shown.",
    ) {
    private val iconOption = FixOption(
        "collapsedCategoriesVoiceIcon",
        "Voice icon on the category",
        "A small voice icon after a collapsed category's name while someone's in one of its voice channels.",
        true,
    )

    /**
     * Like Discord's own rule for text channels: a collapsed category still shows its unread channels unless it's
     * muted. So by default only muted categories hide their busy voice channels.
     */
    private val mutedOnlyOption = FixOption(
        "collapsedCategoriesMutedOnly",
        "Only muted categories",
        "Only muted categories hide their voice channels with people in them, the way collapsed categories still " +
            "show unread channels unless they're muted. Turn off to hide them in every collapsed category.",
        true,
    )

    override val fixOptions get() = listOf(mutedOnlyOption, iconOption)

    /** Collapsed categories with someone in a voice channel hidden here. */
    @Volatile private var activeCategories: Set<Long> = emptySet()

    /** The icon added to each category row, held weakly: it's inside its row (the key), so a strong one kept every row. */
    private val icons = Collections.synchronizedMap(WeakHashMap<View, WeakReference<ImageView>>())

    override fun start(context: Context) {
        ChannelListParts.watchList(patcher)
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            PreHook { call ->
                val model = call.args[0] as? WidgetChannelListModel ?: return@PreHook
                val items = model.items ?: return@PreHook
                call.args[0] = ChannelListParts.withItems(model, collapse(items))
            },
        )
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelCategory::class.java.getDeclaredMethod(
                "onConfigure",
                Int::class.javaPrimitiveType,
                ChannelListItem::class.java,
            ),
            Hook { call ->
                val row = (call.thisObject as androidx.recyclerview.widget.RecyclerView.ViewHolder).itemView
                val category = call.args[1] as? ChannelListItemCategory ?: return@Hook
                val show = started && isOptionOn(iconOption) && category.isCollapsed &&
                    category.channel.k() in activeCategories
                val icon = icons[row]?.get() ?: if (show) addIcon(row) else null
                icon?.visibility = if (show) View.VISIBLE else View.GONE
            },
        )
        ChannelListParts.refreshList()
    }

    override fun stop(context: Context) {
        activeCategories = emptySet()
        for (icon in ArrayList(icons.values)) icon.get()?.visibility = View.GONE
        ChannelListParts.refreshList()
    }

    /** The icon is drawn with the list; no restart needed. */
    override fun onOptionChanged(option: FixOption) {
        ChannelListParts.refreshList()
    }

    /** [items] without the voice rows of collapsed categories (except the channel you're in). */
    private fun collapse(items: List<ChannelListItem>): List<ChannelListItem> {
        val out = ArrayList<ChannelListItem>(items.size)
        val active = HashSet<Long>()
        val mutedOnly = isOptionOn(mutedOnlyOption)
        var collapsedId = 0L
        // Whether the voice channel before this row was hidden: its people and audience rows go with it.
        var hiding = false
        for (item in items) {
            when (item) {
                is ChannelListItemCategory -> {
                    val hides = item.isCollapsed && (item.isMuted || !mutedOnly)
                    collapsedId = if (hides) item.channel.k() else 0L
                    hiding = false
                    out.add(item)
                }
                is ChannelListItemVoiceUser, is ChannelListItemStageAudienceCount -> if (!hiding) out.add(item)
                is ChannelListVocalItem -> {
                    val channel = item.channel
                    hiding = collapsedId != 0L && channel.u() == collapsedId && !connectedTo(item)
                    if (hiding) {
                        if (item.numUsersConnected > 0) active.add(collapsedId)
                    } else {
                        out.add(item)
                    }
                }
                else -> {
                    hiding = false
                    out.add(item)
                }
            }
        }
        activeCategories = active
        return out
    }

    private fun connectedTo(item: ChannelListVocalItem): Boolean = when (item) {
        is ChannelListItemVoiceChannel -> item.voiceSelected || item.textSelected
        is ChannelListItemStageVoiceChannel -> item.selected
        else -> false
    }

    /** A 14dp voice icon after the category's name, in the name's color. */
    private fun addIcon(row: View): ImageView? {
        val name = row.findViewById<TextView>(Utils.getResId("channels_item_category_name", "id")) ?: return null
        // The row itself, or the group Modern channel list puts the name in.
        val layout = name.parent as? LinearLayout ?: return null
        val drawable = Utils.getResId("ic_channel_voice", "drawable").takeIf { it != 0 } ?: return null
        val context = row.context
        val icon = ImageView(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, drawable)?.mutate())
            setColorFilter(ThemeUi.color(context, "colorChannelDefault", Color.GRAY))
            contentDescription = "Someone's in a voice channel"
            visibility = View.GONE
        }
        val size = ThemeUi.dp(context, 14)
        // The name takes the row's free width (weight 1): it gives up the icon's room only while the icon shows.
        layout.addView(
            icon,
            layout.indexOfChild(name) + 1,
            LinearLayout.LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, 8) },
        )
        icons[row] = WeakReference(icon)
        return icon
    }
}
