package com.github.yutaplug.fixes.channellist

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.api.channel.Channel
import com.discord.stores.StoreStream
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelListUnreads
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemCategory
import com.discord.widgets.channels.list.items.ChannelListItemEventsSeparator
import com.discord.widgets.channels.list.items.ChannelListItemStageAudienceCount
import com.discord.widgets.channels.list.items.ChannelListItemStageVoiceChannel
import com.discord.widgets.channels.list.items.ChannelListItemTextChannel
import com.discord.widgets.channels.list.items.ChannelListItemThread
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.discord.widgets.channels.list.items.ChannelListItemVoiceUser
import com.github.yutaplug.fixes.Fix
import org.json.JSONObject

/**
 * Favorite channels, like newer Discord's mobile app: "Favorite Channel" / "Unfavorite Channel" in the sheet that
 * opens when you hold a server channel, and a Favorites category at the top of the server's channel list with them
 * (moved there, with their threads and who's in a voice channel). It collapses like any category. Favorites are the
 * favorited channels in your account's settings, the same as the official apps, so they sync both ways.
 */
internal class FavoriteChannelsFix :
    Fix(
        "FavoriteChannels",
        "Favorite channels",
        "Favorite channels from the sheet that opens when you hold one; they're shown in a Favorites category at the " +
            "top of the server. Favorites are saved to your account, like on newer Discord.",
    ) {
    private val rowId = View.generateViewId()

    /** Each server's made-up Favorites category channel. */
    private val categories = HashMap<Long, Channel>()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsListItemChannelActions::class.java.getDeclaredMethod("configureUI", WidgetChannelsListItemChannelActions.Model::class.java),
            Hook { call ->
                val sheet = call.thisObject as WidgetChannelsListItemChannelActions
                val channel = (call.args[0] as WidgetChannelsListItemChannelActions.Model).channel
                val row = ChannelListParts.sheetRow(sheet, rowId, Utils.getResId("text_action_mark_as_read", "id")) ?: return@Hook
                val guildId = channel.i()
                if (guildId == 0L || channel.D() !in FAVORABLE_TYPES) {
                    row.visibility = View.GONE
                    return@Hook
                }
                row.visibility = View.VISIBLE
                val favorite = ChannelListParts.isFavorited(guildId, channel.k())
                ChannelListParts.label(row, if (favorite) "Unfavorite Channel" else "Favorite Channel", "ic_star_24dp")
                row.setOnClickListener {
                    sheet.dismiss()
                    ChannelListParts.setFavorited(Utils.appContext, guildId, channel.k(), !favorite) { error ->
                        if (error != null) Utils.showToast("Couldn't ${if (favorite) "unfavorite" else "favorite"} the channel: $error")
                    }
                }
            },
        )

        ChannelListParts.watchList(patcher)
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            PreHook { call ->
                val model = call.args[0] as WidgetChannelListModel
                val guildId = model.selectedGuild?.id ?: return@PreHook
                if (!model.isGuildSelected) return@PreHook
                try {
                    withFavorites(model, guildId)?.let { call.args[0] = it }
                } catch (e: Throwable) {
                    logger.error("Couldn't show the favorite channels", e)
                }
            },
        )

        // The Favorites category isn't a real channel: holding it (category actions) and its + button do nothing.
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelCategory::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChannelListItem::class.java),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemCategory ?: return@Hook
                if (item.channel.k() != FAVORITES_ID) return@Hook
                (call.thisObject as WidgetChannelsListAdapter.ItemChannelCategory).itemView.setOnLongClickListener(null)
            },
        )
    }

    override fun stop(context: Context) {
        categories.clear()
    }

    /** [model] with the Favorites category on top, or null when the server has no favorite channels. */
    private fun withFavorites(model: WidgetChannelListModel, guildId: Long): WidgetChannelListModel? {
        val channels = StoreStream.getChannels().getChannelsForGuild(guildId) ?: return null
        val favorites = channels.values.filter { it.D() in FAVORABLE_TYPES && ChannelListParts.isFavorited(guildId, it.k()) }
        if (favorites.isEmpty()) return null
        val favoriteIds = favorites.map { it.k() }.toHashSet()

        // Each favorite's rows (itself, its threads, who's in it), in the list's order, taken out of their place.
        val rest = ArrayList<ChannelListItem>(model.items.size)
        val moved = LinkedHashMap<Long, MutableList<ChannelListItem>>()
        for (item in model.items) {
            val owner = ownerOf(item)
            if (owner != null && owner in favoriteIds) moved.getOrPut(owner) { ArrayList() }.add(item) else rest.add(item)
        }
        // Favorites Discord left out (in a collapsed category and read): text channels are added back as read rows.
        val permissions = StoreStream.getPermissions().permissionsByChannel
        for (channel in favorites.sortedBy { it.w() }) {
            if (channel.k() in moved || channel.D() !in TEXT_TYPES) continue
            if ((permissions[channel.k()] ?: 0L) and VIEW_CHANNEL == 0L) continue
            val muted = StoreStream.getUserGuildSettings().guildSettings[guildId]?.getChannelOverride(channel.k())?.isMuted ?: false
            moved[channel.k()] = mutableListOf(ChannelListItemTextChannel(channel, false, 0, false, muted, false, false, false, false))
        }
        if (moved.isEmpty()) return null

        val collapsed = StoreStream.getStoreChannelCategories().collapsedCategories[guildId]?.contains(FAVORITES_ID) == true
        val section = ArrayList<ChannelListItem>()
        section.add(ChannelListItemCategory(category(guildId), collapsed, false, false))
        for (rows in moved.values) {
            // A collapsed category still shows its unread and selected channels, like Discord's own.
            if (collapsed && !rows.any { isUnreadOrSelected(it) }) continue
            section.addAll(rows)
        }

        // Above the server's first category or channel (below its banner, events and such).
        var at = 0
        while (at < rest.size && !isChannelRow(rest[at])) at++
        val items = ArrayList<ChannelListItem>(rest.size + section.size)
        items.addAll(rest.subList(0, at))
        items.addAll(section)
        // Channels without a category come next and would look like part of Favorites: Discord's own divider
        // (the line under its events row) sets them apart.
        if (at < rest.size && rest[at] !is ChannelListItemCategory) items.add(divider())
        items.addAll(rest.subList(at, rest.size))
        return ChannelListParts.withItems(model, items)
    }

    /** The channel a row belongs to: a channel's own, a thread's parent, a voice channel's for who's in it. */
    private fun ownerOf(item: ChannelListItem): Long? = when (item) {
        is ChannelListItemTextChannel -> item.channel.k()
        is ChannelListItemVoiceChannel -> item.channel.k()
        is ChannelListItemStageVoiceChannel -> item.channel.k()
        is ChannelListItemVoiceUser -> item.channel.k()
        is ChannelListItemStageAudienceCount -> item.channel.k()
        is ChannelListItemThread -> item.channel.u()
        else -> null
    }

    private fun isChannelRow(item: ChannelListItem) = item is ChannelListItemCategory || ownerOf(item) != null

    private fun isUnreadOrSelected(item: ChannelListItem): Boolean = when {
        item is ChannelListItemTextChannel && item.selected -> true
        item is ChannelListItemVoiceChannel && item.textSelected -> true
        item is ChannelListItemThread && item.selected -> true
        else -> (item as? WidgetChannelListUnreads.UnreadItem)?.isUnread == true
    }

    /**
     * Discord's separator row, a thin line. Its diff key is made from a boolean only ("14true"/"14false"), so it's
     * given its own, or the list could mix it up with the server's events separator.
     */
    private fun divider(): ChannelListItem {
        val item = ChannelListItemEventsSeparator(false)
        try {
            ChannelListItemEventsSeparator::class.java.getDeclaredField("key").apply { isAccessible = true }
                .set(item, "favorites_divider")
        } catch (_: Throwable) {
        }
        return item
    }

    /** A made-up category channel named Favorites, for Discord's own category row. */
    private fun category(guildId: Long): Channel = categories.getOrPut(guildId) {
        val json = JSONObject()
            .put("id", FAVORITES_ID.toString())
            .put("guild_id", guildId.toString())
            .put("type", CATEGORY)
            .put("name", "Favorites")
            .put("position", -1)
        GsonUtils.gsonRestApi.fromJson(json.toString(), Channel::class.java)
    }

    private companion object {
        /** Not a real snowflake, so it can't clash with a channel. */
        const val FAVORITES_ID = 1L
        const val CATEGORY = 4
        const val VIEW_CHANNEL = 1L shl 10
        val TEXT_TYPES = setOf(0, 5)

        /** Text, voice, announcement, stage and forum channels. */
        val FAVORABLE_TYPES = setOf(0, 2, 5, 13, 15)
    }
}
