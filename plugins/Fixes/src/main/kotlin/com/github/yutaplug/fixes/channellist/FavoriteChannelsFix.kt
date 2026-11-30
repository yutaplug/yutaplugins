package com.github.yutaplug.fixes.channellist

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.discord.views.CheckedSetting
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheet
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheetViewModel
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
import com.github.yutaplug.fixes.FixOption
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
            "top of the server, and all of them in Favorites under the Direct Messages button. Favorites are saved " +
            "to your account, like on newer Discord.",
    ) {
    private val rowId = View.generateViewId()
    private val sheetSwitchId = View.generateViewId()

    /** Each server's made-up Favorites category channel. */
    private val categories = HashMap<Long, Channel>()

    private val serverOption = FixOption(
        SERVER_KEY,
        "Favorites server",
        "Shows Favorites under the Direct Messages button, with the favorite channels of all your servers. Hold it " +
            "to hide it or reset your favorites.",
        true,
    )

    override val fixOptions get() = listOf(serverOption)

    private var server: FavoritesServer? = null

    fun serverShown() = isOptionOn(serverOption)

    /** Hide Favorites: turns the option off, so it can be turned back on in the settings. */
    fun hideServer() {
        settings.setBool(SERVER_KEY, false)
        Utils.showToast("Favorites hidden. Turn it back on in Fixes → Favorite channels → Favorites server.")
        onOptionChanged(serverOption)
    }

    fun isServerCollapsed(guildId: Long) = guildId.toString() in collapsedServers()

    fun setServerCollapsed(guildId: Long, collapsed: Boolean) {
        val ids = collapsedServers().toMutableSet()
        if (collapsed) ids.add(guildId.toString()) else ids.remove(guildId.toString())
        settings.setString(COLLAPSED_KEY, ids.joinToString(","))
    }

    private fun collapsedServers(): Set<String> = idSet(COLLAPSED_KEY)

    /** Servers whose Favorites category was closed with its X (shown again from the server's sheet). */
    private fun isCategoryHidden(guildId: Long) = guildId.toString() in idSet(HIDDEN_KEY)

    private fun setCategoryHidden(guildId: Long, hidden: Boolean) {
        val ids = idSet(HIDDEN_KEY).toMutableSet()
        if (hidden) ids.add(guildId.toString()) else ids.remove(guildId.toString())
        settings.setString(HIDDEN_KEY, ids.joinToString(","))
        ChannelListParts.refreshList()
    }

    private fun idSet(key: String): Set<String> = settings.getString(key, "").split(',').filter { it.isNotEmpty() }.toSet()

    /**
     * The category row's + button (only shown to people who can make channels) as an X on the Favorites category.
     * Rows are reused for other categories, so they get their + back.
     */
    private fun configureCloseButton(row: View, category: Channel) {
        val button = row.findViewById<ImageView>(Utils.getResId("channels_item_category_add", "id")) ?: return
        if (category.k() != FAVORITES_ID || server?.isServerCategory(category) == true) {
            if (button.tag == CLOSE_TAG) {
                button.tag = null
                button.setImageResource(Utils.getResId("ic_add_24dp", "drawable"))
                Utils.getResId("guild_settings_action_filter_channel_create", "string").takeIf { it != 0 }
                    ?.let { button.contentDescription = button.context.getString(it) }
            }
            return
        }
        button.tag = CLOSE_TAG
        button.setImageResource(Utils.getResId("ic_close_24dp", "drawable"))
        button.contentDescription = "Hide Favorites"
        button.visibility = View.VISIBLE
        val guildId = category.i()
        button.setOnClickListener { view ->
            setCategoryHidden(guildId, true)
            val activity = ChannelListParts.activityOf(view.context) ?: return@setOnClickListener
            val dialog = ConfirmDialog()
                .setTitle("Favorites hidden")
                .setDescription(
                    "Favorites won't show at the top of this server anymore. To show it again, tap the server's " +
                        "name above the channel list and turn on Show Favorites.",
                )
            dialog.setOnOkListener { dialog.dismiss() }
            dialog.show(activity.supportFragmentManager, "FixesFavoritesHidden")
            try {
                activity.supportFragmentManager.executePendingTransactions()
                dialog.okButton.setText("Got it")
                dialog.cancelButton.visibility = View.GONE
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * A Show Favorites switch in the server's sheet (tap the server name), under Hide Muted Channels: a copy of that
     * row. Only for servers with favorite channels.
     */
    private fun configureSheetSwitch(sheet: WidgetGuildProfileSheet, guildId: Long) {
        val root = sheet.view ?: return
        val hideMutedId = Utils.getResId("guild_profile_sheet_hide_muted_channels", "id")
        var row = root.findViewById<CheckedSetting>(sheetSwitchId)
        if (row == null) {
            val hideMuted = root.findViewById<View>(hideMutedId) ?: return
            val container = hideMuted.parent as? ViewGroup ?: return
            val copy = LayoutInflater.from(root.context)
                .inflate(Utils.getResId("widget_guild_profile_actions", "layout"), null)
                .findViewById<CheckedSetting>(hideMutedId) ?: return
            (copy.parent as ViewGroup).removeView(copy)
            copy.id = sheetSwitchId
            copy.setText("Show Favorites")
            container.addView(copy, container.indexOfChild(hideMuted) + 1)
            row = copy
        }
        val hasFavorites = ChannelListParts.favoritesByGuild()[guildId]?.isNotEmpty() == true
        row.visibility = if (hasFavorites) View.VISIBLE else View.GONE
        row.setOnCheckedListener(null)
        row.isChecked = !isCategoryHidden(guildId)
        row.setOnCheckedListener { on -> setCategoryHidden(guildId, !on) }
    }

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
                val favorites = server
                if (favorites != null && favorites.open) {
                    try {
                        favorites.channelList(model)?.let { call.args[0] = it }
                    } catch (e: Throwable) {
                        logger.error("Couldn't show Favorites", e)
                    }
                    return@PreHook
                }
                val guildId = model.selectedGuild?.id ?: return@PreHook
                if (!model.isGuildSelected) return@PreHook
                try {
                    withFavorites(model, guildId)?.let { call.args[0] = it }
                } catch (e: Throwable) {
                    logger.error("Couldn't show the favorite channels", e)
                }
            },
        )

        // The Favorites category (and each server's category in the Favorites server) isn't a real channel: holding it
        // (category actions) and its + button do nothing.
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelCategory::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChannelListItem::class.java),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemCategory ?: return@Hook
                val row = (call.thisObject as WidgetChannelsListAdapter.ItemChannelCategory).itemView
                configureCloseButton(row, item.channel)
                if (item.channel.k() != FAVORITES_ID && server?.isServerCategory(item.channel) != true) return@Hook
                row.setOnLongClickListener(null)
            },
        )

        patcher.patch(
            WidgetGuildProfileSheet::class.java.getDeclaredMethod("configureUI", WidgetGuildProfileSheetViewModel.ViewState.Loaded::class.java),
            Hook { call ->
                val loaded = call.args[0] as WidgetGuildProfileSheetViewModel.ViewState.Loaded
                try {
                    configureSheetSwitch(call.thisObject as WidgetGuildProfileSheet, loaded.guildId)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Show Favorites to the server sheet", e)
                }
            },
        )

        if (serverShown()) server = FavoritesServer(this).also { it.start(patcher) }
    }

    override fun stop(context: Context) {
        server?.stop()
        server = null
        categories.clear()
    }

    /** [model] with the Favorites category on top, or null when the server has no favorite channels. */
    private fun withFavorites(model: WidgetChannelListModel, guildId: Long): WidgetChannelListModel? {
        if (isCategoryHidden(guildId)) return null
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
        const val SERVER_KEY = "favoritesServer"
        const val COLLAPSED_KEY = "favoritesServerCollapsed"
        const val HIDDEN_KEY = "favoritesHiddenServers"
        const val CLOSE_TAG = "fixes_favorites_close"
        const val CATEGORY = 4
        const val VIEW_CHANNEL = 1L shl 10
        val TEXT_TYPES = setOf(0, 5)

        /** Text, voice, announcement, stage and forum channels. */
        val FAVORABLE_TYPES = setOf(0, 2, 5, 13, 15)
    }
}
