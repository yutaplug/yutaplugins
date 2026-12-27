package com.github.yutaplug.fixes.channellist

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.discord.views.CheckedSetting
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheet
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheetViewModel
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.channel.Channel
import com.discord.models.domain.ModelPayload
import com.discord.stores.StoreCollapsedChannelCategories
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
import rx.Subscription

/**
 * Favorite channels and DMs, from the sheet that opens when you hold one. They're listed in the Favorites server under
 * the Direct Messages button ([FavoritesServer]). A server's favorites are also moved into a Favorites category at the
 * top of its channel list (with their threads and who's in a voice channel; it collapses like any category), unless
 * that option is off: then they stay in their place, like on desktop. Favorites are the favorites in your account's
 * settings ([FavoriteList]), the ones desktop Discord's Favorites shows.
 *
 * The Pinned channels option adds Pin Channel too: pins are the FAVORITED flag of the channel's notification settings
 * ([ChannelListParts]), as the official mobile apps keep them, and only go in a Pinned category at the top of their
 * own server. A channel that's both is listed under Favorites.
 */
internal class FavoriteChannelsFix :
    Fix(
        "FavoriteChannels",
        "Favorite channels",
        "Favorite channels and DMs from the sheet that opens when you hold one: they show in Favorites under the " +
            "Direct Messages button, like desktop Discord, and channels move to the top of their server too. Saved to " +
            "your account, or only on this phone with an option (no limit without Nitro).",
    ) {
    private val rowId = View.generateViewId()
    private val favoriteRowId = View.generateViewId()
    private val sheetSwitchId = View.generateViewId()

    /** Each server's made-up Favorites and Pinned category channels, by "server/category id". */
    private val categories = HashMap<String, Channel>()

    private val serverOption = FixOption(
        SERVER_KEY,
        "Favorites server",
        "Shows Favorites under the Direct Messages button, with your favorite DMs, the favorite channels of all your " +
            "servers and the categories you made for them in newer Discord. Hold it to hide it or reset your favorites.",
        true,
    )

    private val topOption = FixOption(
        TOP_KEY,
        "Favorites at the top of their server",
        "Moves a server's favorite channels into a Favorites category at the top of its channel list. Off, they stay " +
            "in their own categories there, like on desktop Discord, and only the Favorites server has them together.",
        true,
    )

    private val pinsOption = FixOption(
        PINS_KEY,
        "Pinned channels",
        "Also adds Pin Channel. Pins go to the top of their own server, in a Pinned category, and are the " +
            "same pins as the official mobile apps'. Favorites also show in the Favorites server and are the same " +
            "favorites as desktop Discord's.",
        false,
    )

    private val serverPinsOption = FixOption(
        SERVER_PINS_KEY,
        "Pinned channels in Favorites server",
        "Also lists your pinned channels in the Favorites server, with your favorites.",
        false,
    )

    private val closeOption = FixOption(
        CLOSE_KEY,
        "Close button on categories",
        "Shows an X on the Favorites and Pinned categories at the top of a server, to hide them there. Off, you can " +
            "still hide or show them with Show Favorites in the server's sheet (tap the server's name).",
        false,
    )

    private val deviceOption = FixOption(
        DEVICE_KEY,
        "Only on this device",
        "Keeps your favorites on this phone instead of your account, with no limit: without Nitro, Discord keeps " +
            "only 3. They start as a copy of your account's favorites, which stay as they are on your other devices.",
        false,
    )

    override val fixOptions get() = listOf(serverOption, topOption, pinsOption, serverPinsOption, closeOption, deviceOption)

    override fun blockedReason(option: FixOption): String? =
        if (option === closeOption && !isOptionOn(topOption) && !isOptionOn(pinsOption)) {
            "Favorites at the top of their server and Pinned channels are off, so there's no category to close."
        } else {
            null
        }

    /** Pins apply right away (the lists are drawn again); the Favorites server needs a restart of the fix. */
    override fun onOptionChanged(option: FixOption) {
        when {
            option === serverOption -> super.onOptionChanged(option)
            option === serverPinsOption -> server?.favoritesChanged()
            option === deviceOption -> {
                FavoriteList.device = if (isOptionOn(deviceOption)) settings else null
                server?.favoritesChanged()
                ChannelListParts.refreshList()
            }
            else -> ChannelListParts.refreshList()
        }
    }

    /**
     * Channels favorited before 1.1.14 became pins, and 1.1.16 put pins behind this option (off), so they vanished
     * for those users. Whoever has pins and never set the option gets it on, and sees them again.
     */
    private fun pinsShown(): Boolean {
        if (!settings.exists(PINS_KEY) && ChannelListParts.pinnedByGuild().isNotEmpty()) {
            settings.setBool(PINS_KEY, true)
            logger.info("You have pinned channels: turned Pinned channels on")
        }
        return isOptionOn(pinsOption)
    }

    private var server: FavoritesServer? = null

    /** Closes the Favorites server if it's open. */
    fun leaveServer() {
        server?.leave()
    }

    /**
     * The channels with unread messages, for the rows made here: Discord leaves a channel out of its list when its
     * category is collapsed and muted, even if it has unread messages, so its row can't be taken from there.
     */
    @Volatile private var unreadIds: Set<Long> = emptySet()
    private var unreadWatch: Subscription? = null

    fun serverShown() = isOptionOn(serverOption)

    /** Whether the Favorites server also lists pinned channels. */
    fun serverShowsPins() = isOptionOn(serverPinsOption)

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

    /** Servers whose Pinned category was closed with its X (shown again from the server's sheet). */
    private fun isCategoryHidden(guildId: Long) = guildId.toString() in idSet(HIDDEN_KEY)

    private fun setCategoryHidden(guildId: Long, hidden: Boolean) {
        val ids = idSet(HIDDEN_KEY).toMutableSet()
        if (hidden) ids.add(guildId.toString()) else ids.remove(guildId.toString())
        settings.setString(HIDDEN_KEY, ids.joinToString(","))
        ChannelListParts.refreshList()
    }

    private fun idSet(key: String): Set<String> = settings.getString(key, "").split(',').filter { it.isNotEmpty() }.toSet()

    /**
     * The category row's + button (only shown to people who can make channels) as an X on the Pinned category.
     * Rows are reused for other categories, so they get their + back. With the close button option off, the top
     * categories have no button at all.
     */
    private fun configureCloseButton(row: View, category: Channel) {
        val button = row.findViewById<ImageView>(Utils.getResId("channels_item_category_add", "id")) ?: return
        val top = isTopCategory(category) && server?.isServerCategory(category) != true
        if (!top || !isOptionOn(closeOption)) {
            if (button.tag == CLOSE_TAG) {
                button.tag = null
                button.setImageResource(Utils.getResId("ic_add_24dp", "drawable"))
                Utils.getResId("guild_settings_action_filter_channel_create", "string").takeIf { it != 0 }
                    ?.let { button.contentDescription = button.context.getString(it) }
            }
            if (top) button.visibility = View.GONE
            return
        }
        button.tag = CLOSE_TAG
        button.setImageResource(Utils.getResId("ic_close_24dp", "drawable"))
        button.contentDescription = "Hide ${category.p()}"
        button.visibility = View.VISIBLE
        val guildId = category.i()
        button.setOnClickListener { view ->
            setCategoryHidden(guildId, true)
            val activity = ChannelListParts.activityOf(view.context) ?: return@setOnClickListener
            val dialog = ConfirmDialog()
                .setTitle("Hidden from the top")
                .setDescription(
                    "${topLabel()} won't show at the top of this server anymore. They're still in their own " +
                        "categories. To show them again, tap the server's name above the channel list and turn on " +
                        "Show ${topLabel()}.",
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
     * row. Only for servers with favorite (or, with the option, pinned) channels.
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
            container.addView(copy, container.indexOfChild(hideMuted) + 1)
            row = copy
        }
        row.setText("Show ${topLabel()}")
        val hasFavorites = isOptionOn(topOption) && FavoriteList.byGuild()[guildId]?.isNotEmpty() == true
        val hasPinned = pinsShown() && ChannelListParts.pinnedByGuild()[guildId]?.isNotEmpty() == true
        row.visibility = if (hasFavorites || hasPinned) View.VISIBLE else View.GONE
        row.setOnCheckedListener(null)
        row.isChecked = !isCategoryHidden(guildId)
        row.setOnCheckedListener { on -> setCategoryHidden(guildId, !on) }
    }

    override fun start(context: Context) {
        keepCollapsed()
        // Updated as the change is published, before Discord's channel list model (built from the same set, then
        // handed to the main thread) is drawn with it.
        unreadWatch = StoreStream.getReadStates().unreadChannelIds.subscribe { unreadIds = this ?: emptySet() }
        patcher.patch(
            WidgetChannelsListItemChannelActions::class.java.getDeclaredMethod("configureUI", WidgetChannelsListItemChannelActions.Model::class.java),
            Hook { call ->
                val sheet = call.thisObject as WidgetChannelsListItemChannelActions
                val channel = (call.args[0] as WidgetChannelsListItemChannelActions.Model).channel
                val pinRow = ChannelListParts.sheetRow(sheet, rowId, Utils.getResId("text_action_mark_as_read", "id")) ?: return@Hook
                val favoriteRow = ChannelListParts.sheetRow(sheet, favoriteRowId, rowId) ?: return@Hook
                val guildId = channel.i()
                val channelId = channel.k()
                if (guildId == 0L && channel.D() in FavoritesServer.DM_TYPES) {
                    pinRow.visibility = View.GONE
                    // Only the Favorites server shows favorite DMs.
                    val favorite = FavoriteList.isFavorite(channelId)
                    favoriteRow.visibility = if (favorite || serverShown()) View.VISIBLE else View.GONE
                    setUpFavoriteRow(sheet, favoriteRow, channelId, favorite, "DM")
                    return@Hook
                }
                if (guildId == 0L || channel.D() !in FAVORABLE_TYPES) {
                    pinRow.visibility = View.GONE
                    favoriteRow.visibility = View.GONE
                    return@Hook
                }
                pinRow.visibility = if (pinsShown()) View.VISIBLE else View.GONE
                val pinned = ChannelListParts.isPinned(guildId, channelId)
                ChannelListParts.label(pinRow, if (pinned) "Unpin Channel" else "Pin Channel", "ic_pin_24dp")
                pinRow.setOnClickListener {
                    sheet.dismiss()
                    setPinned(guildId, channelId, !pinned)
                }
                favoriteRow.visibility = View.VISIBLE
                setUpFavoriteRow(sheet, favoriteRow, channelId, FavoriteList.isFavorite(channelId), "Channel")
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
                    withTopSections(model, guildId)?.let { call.args[0] = it }
                } catch (e: Throwable) {
                    logger.error("Couldn't show the favorite channels", e)
                }
            },
        )

        // The Pinned category (and each server's category in the Favorites server) isn't a real channel: holding it
        // (category actions) and its + button do nothing.
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelCategory::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChannelListItem::class.java),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemCategory ?: return@Hook
                val row = (call.thisObject as WidgetChannelsListAdapter.ItemChannelCategory).itemView
                configureCloseButton(row, item.channel)
                if (!isTopCategory(item.channel) && server?.isServerCategory(item.channel) != true) return@Hook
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
                    logger.error("Couldn't add Show Pinned to the server sheet", e)
                }
            },
        )

        if (serverShown()) server = FavoritesServer(this).also { it.start(patcher) }
        FavoriteList.onChange = {
            server?.favoritesChanged()
            ChannelListParts.refreshList()
        }
        FavoriteList.device = if (isOptionOn(deviceOption)) settings else null
        FavoriteList.start()
    }

    override fun stop(context: Context) {
        unreadWatch?.unsubscribe()
        unreadWatch = null
        unreadIds = emptySet()
        FavoriteList.onChange = null
        FavoriteList.stop()
        FavoriteList.device = null
        server?.stop()
        server = null
        categories.clear()
    }

    /** Favorite or Unfavorite in the menu of a channel or DM ([kind], as its row calls it). */
    private fun setUpFavoriteRow(
        sheet: WidgetChannelsListItemChannelActions,
        row: TextView,
        channelId: Long,
        favorite: Boolean,
        kind: String,
    ) {
        ChannelListParts.label(row, if (favorite) "Unfavorite $kind" else "Favorite $kind", "ic_star_24dp")
        row.setOnClickListener {
            sheet.dismiss()
            FavoriteList.set(listOf(channelId), !favorite) { error ->
                if (error == null) return@set
                val what = if (kind == "DM") "DM" else "channel"
                Utils.showToast("Couldn't ${if (favorite) "unfavorite" else "favorite"} the $what: $error")
            }
        }
    }

    private fun setPinned(guildId: Long, channelId: Long, pinned: Boolean) {
        ChannelListParts.setPinned(Utils.appContext, guildId, channelId, pinned) { error ->
            if (error != null) Utils.showToast("Couldn't ${if (pinned) "pin" else "unpin"} the channel: $error")
        }
    }

    /** What the top of a server lists, for the close button and the server sheet's switch. */
    private fun topLabel() = when {
        !pinsShown() -> "Favorites"
        isOptionOn(topOption) -> "Favorites and Pinned"
        else -> "Pinned"
    }

    /** The made-up Favorites and Pinned categories at the top of a server (not those of the Favorites server). */
    private fun isTopCategory(category: Channel) = category.k() == FAVORITES_ID || category.k() == PINNED_ID

    /**
     * [model] with a Favorites category on top holding the server's favorite channels and, with the option, a Pinned
     * one under it for its pinned channels that aren't in the first. Null when there's nothing to move.
     */
    private fun withTopSections(model: WidgetChannelListModel, guildId: Long): WidgetChannelListModel? {
        if (isCategoryHidden(guildId)) return null
        val withFavorites = isOptionOn(topOption)
        if (!withFavorites && !pinsShown()) return null
        val channels = StoreStream.getChannels().getChannelsForGuild(guildId) ?: return null
        val favoriteIds = (if (withFavorites) FavoriteList.byGuild()[guildId] else null) ?: emptySet()
        val favorites = channels.values.filter { it.D() in FAVORABLE_TYPES && it.k() in favoriteIds }
        if (favorites.size < favoriteIds.size) {
            logger.verbose("Server $guildId: ${favoriteIds.size - favorites.size} favorites aren't channels that can be moved")
        }
        val pinned = if (pinsShown()) {
            channels.values.filter { it.D() in FAVORABLE_TYPES && it.k() !in favoriteIds && ChannelListParts.isPinned(guildId, it.k()) }
        } else {
            emptyList()
        }
        if (favorites.isEmpty() && pinned.isEmpty()) return null
        val movedIds = HashSet<Long>()
        for (channel in favorites) movedIds.add(channel.k())
        for (channel in pinned) movedIds.add(channel.k())

        // Each moved channel's rows (itself, its threads, who's in it), in the list's order, taken out of their place.
        val rest = ArrayList<ChannelListItem>(model.items.size)
        val rowsOf = HashMap<Long, MutableList<ChannelListItem>>()
        for (item in model.items) {
            val owner = ownerOf(item)
            if (owner != null && owner in movedIds) rowsOf.getOrPut(owner) { ArrayList() }.add(item) else rest.add(item)
        }

        val section = ArrayList<ChannelListItem>()
        addCategory(section, guildId, FAVORITES_ID, "Favorites", FavoriteList.layout().inOneList(favorites), rowsOf)
        addCategory(section, guildId, PINNED_ID, "Pinned", pinned.sortedBy { it.w() }, rowsOf)
        if (section.isEmpty()) {
            logger.verbose("Server $guildId: ${favorites.size} favorite and ${pinned.size} pinned channels, none in its list to move")
            return null
        }

        // Above the server's first category or channel (below its banner, events and such).
        var at = 0
        while (at < rest.size && !isChannelRow(rest[at])) at++
        val items = ArrayList<ChannelListItem>(rest.size + section.size)
        items.addAll(rest.subList(0, at))
        items.addAll(section)
        // Channels without a category come next and would look like part of the last category on top: Discord's own
        // divider (the line under its events row) sets them apart.
        if (at < rest.size && rest[at] !is ChannelListItemCategory) items.add(divider())
        items.addAll(rest.subList(at, rest.size))
        return ChannelListParts.withItems(model, items)
    }

    /**
     * Adds a made-up category named [name] with [channels]' rows to [section], in the order given. Channels Discord left
     * out of its list (read, in a muted category or without anyone in them, while it's collapsed) get their rows
     * from [ServerRows]; nothing is added when none of them can be shown.
     */
    private fun addCategory(
        section: MutableList<ChannelListItem>,
        guildId: Long,
        id: Long,
        name: String,
        channels: List<Channel>,
        rowsOf: Map<Long, List<ChannelListItem>>,
    ) {
        if (channels.isEmpty()) return
        val missing by lazy { ServerRows(guildId, unreadIds, StoreStream.getMentions().mentionCounts) }
        val groups = ArrayList<List<ChannelListItem>>()
        for (channel in channels) {
            val rows = rowsOf[channel.k()]
            if (rows != null) {
                groups.add(rows)
                continue
            }
            val row = missing.of(channel) ?: continue
            groups.add(listOf(row) + missing.peopleUnder(channel))
        }
        if (groups.isEmpty()) return
        val collapsed = StoreStream.getStoreChannelCategories().collapsedCategories[guildId]?.contains(id) == true
        section.add(ChannelListItemCategory(category(guildId, id, name), collapsed, false, false))
        for (rows in groups) {
            // A collapsed category still shows its unread and selected channels, like Discord's own.
            if (collapsed && !rows.any { isUnreadOrSelected(it) }) continue
            section.addAll(rows)
        }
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
        item is ChannelListItemTextChannel -> item.selected || item.mentionCount > 0 || (item.isUnread && !item.muted)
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

    /** A made-up category channel for Discord's own category row: Favorites or Pinned, by [id], in one server. */
    private fun category(guildId: Long, id: Long, name: String): Channel = categories.getOrPut("$guildId/$id") {
        val json = JSONObject()
            .put("id", id.toString())
            .put("guild_id", guildId.toString())
            .put("type", CATEGORY)
            .put("name", name)
            .put("position", -1)
        GsonUtils.gsonRestApi.fromJson(json.toString(), Channel::class.java)
    }

    /**
     * At every connection (so after each restart) Discord forgets collapsed categories that aren't channels of their
     * server, which the made-up ones never are. Those are collapsed again right after, in servers you're still in.
     */
    private fun keepCollapsed() {
        val store = StoreCollapsedChannelCategories::class.java
        val collapsedField = store.getDeclaredField("collapsedCategories").apply { isAccessible = true }
        val setCollapsed = store.getDeclaredMethod(
            "setCollapsedState",
            java.lang.Long.TYPE,
            java.lang.Long.TYPE,
            java.lang.Boolean.TYPE,
        ).apply { isAccessible = true }
        // Both hooks run in the same call, on Discord's store thread.
        val kept = ArrayList<Pair<Long, Long>>()
        val connected = store.getDeclaredMethod("handleConnectionOpen", ModelPayload::class.java)
        patcher.patch(
            connected,
            PreHook { call ->
                kept.clear()
                val collapsed = collapsedField.get(call.thisObject) as? Map<*, *> ?: return@PreHook
                for ((guildId, ids) in collapsed) {
                    if (guildId !is Long || ids !is Set<*>) continue
                    if (PINNED_ID in ids) kept.add(guildId to PINNED_ID)
                    if (FAVORITES_ID in ids) kept.add(guildId to FAVORITES_ID)
                }
            },
        )
        patcher.patch(
            connected,
            Hook { call ->
                if (kept.isEmpty()) return@Hook
                val joined = HashSet<Long>()
                for (guild in (call.args[0] as ModelPayload).guilds) joined.add(guild.r())
                for ((guildId, id) in kept) if (guildId in joined) setCollapsed.invoke(call.thisObject, guildId, id, true)
                kept.clear()
            },
        )
    }

    private companion object {
        /**
         * The top categories' ids: not real snowflakes, so they can't clash with a channel. Pinned keeps 1, the id it
         * always had, so Discord's saved collapsed state for it still applies.
         */
        const val PINNED_ID = 1L
        const val FAVORITES_ID = 2L
        const val SERVER_KEY = "favoritesServer"
        const val TOP_KEY = "favoritesOnTop"
        const val PINS_KEY = "favoritesShowPins"
        const val SERVER_PINS_KEY = "favoritesServerPins"
        const val CLOSE_KEY = "favoritesCloseButton"
        const val DEVICE_KEY = "favoritesOnDevice"
        const val COLLAPSED_KEY = "favoritesServerCollapsed"
        /**
         * Servers whose top categories were closed with their X. A new key: the old one ("favoritesHiddenServers")
         * hid only Pinned, and carried over it would hide new favorites in servers where Pinned was once closed.
         */
        const val HIDDEN_KEY = "favoritesTopHiddenServers"
        const val CLOSE_TAG = "fixes_favorites_close"
        const val CATEGORY = 4

        /** Text, voice, announcement, stage and forum channels. */
        val FAVORABLE_TYPES = setOf(0, 2, 5, 13, 15)
    }
}
