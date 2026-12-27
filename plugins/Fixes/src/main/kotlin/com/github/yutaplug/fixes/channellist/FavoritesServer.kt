package com.github.yutaplug.fixes.channellist

import android.graphics.PorterDuff
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.models.guild.Guild
import com.discord.models.presence.Presence
import com.discord.stores.StoreCollapsedChannelCategories
import com.discord.stores.StoreNavigation
import com.discord.stores.StoreStream
import com.discord.stores.StoreThreadsActiveJoined
import com.discord.stores.StoreUserPresence
import com.discord.stores.updates.ObservationDeck
import com.discord.stores.updates.ObservationDeckProvider
import com.discord.utilities.permissions.PermissionUtils
import com.discord.utilities.threads.ThreadUtils
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.items.ChannelListBottomNavSpaceItem
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemCategory
import com.discord.widgets.channels.list.items.ChannelListItemPrivate
import com.discord.widgets.channels.list.items.ChannelListItemThread
import com.discord.widgets.guilds.list.GuildListItem
import com.discord.widgets.guilds.list.GuildListViewHolder
import com.discord.widgets.guilds.list.WidgetGuildListAdapter
import com.discord.widgets.guilds.list.WidgetGuildsList
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.archivedthreads.InactiveThreads
import de.robv.android.xposed.XC_MethodHook
import org.json.JSONArray
import org.json.JSONObject
import rx.Emitter
import rx.Subscription
import java.lang.ref.WeakReference

/**
 * The Favorites server of newer Discord: a star under the Direct Messages button in the server list that shows the
 * favorite DMs, the favorite channels of every server and their threads, each server under its own collapsible
 * category, then the categories of favorites made in newer Discord. Holding it (or tapping the Favorites header)
 * offers Hide Favorites and Reset Favorites.
 *
 * It isn't a real server: Discord's selected server stays whatever it was, and opening a favorite selects that
 * channel's own server as usual. While Favorites is open, the server list shows the star as selected instead, and the
 * channel list shows the favorites (and, with the option, the pinned channels). Choosing another server, Direct
 * Messages, or a channel that isn't listed there (from a link, search or a notification) leaves it.
 */
internal class FavoritesServer(private val owner: FavoriteChannelsFix) {
    /** Whether Favorites is open in place of the selected server. */
    var open = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private val subscriptions = ArrayList<Subscription>()

    /** The server list's adapter and the items Discord last gave it, before the star was added. */
    private var adapter: WeakReference<WidgetGuildListAdapter>? = null
    private var discordItems: List<GuildListItem>? = null

    @Volatile private var unreadChannels: Set<Long> = emptySet()

    /** The active threads you're in, of every server, by their id. */
    @Volatile private var joinedThreads: Map<Long, StoreThreadsActiveJoined.ActiveJoinedThread> = emptyMap()
    private var lastSelectedChannel = 0L
    private var menu: WeakReference<View>? = null

    /** The people of the DMs listed while Favorites is open, and what follows their status. */
    private var watchedPeople: Set<Long> = emptySet()
    private var peopleWatch: Subscription? = null

    /** The voice and stage channels listed while Favorites is open (with their server), and what follows who's in them. */
    private var watchedVoice: Map<Long, Long> = emptyMap()
    private val voiceWatches = ArrayList<Subscription>()

    /** The store's snapshot (jadx shows it as m19getPresences: Discord has two methods named getPresences). */
    private val presencesGetter by lazy {
        StoreUserPresence::class.java.methods.firstOrNull { it.name == "getPresences" && it.returnType == Map::class.java }
    }

    /**
     * A collapsible part of Favorites: the DMs ([DMS_ID]), a server (its id), or one of the account's categories of
     * favorites.
     */
    private class Group(val id: Long, val guildId: Long, val name: String, val channels: List<Channel>)

    /** Each group's made-up category by the group's id, with the name it was made with. */
    private val groupCategories = HashMap<Long, Pair<String, Channel>>()

    private val pseudoGuild: Guild by lazy {
        val json = JSONObject()
            .put("id", GUILD_ID.toString())
            .put("name", "Favorites")
            .put("roles", JSONArray())
            .put("emojis", JSONArray())
            .put("features", JSONArray())
        Guild(GsonUtils.gsonRestApi.fromJson(json.toString(), com.discord.api.guild.Guild::class.java))
    }

    fun start(patcher: FixPatcher) {
        patchServerList(patcher)
        patchChannelList(patcher)
        watchStores()
    }

    fun stop() {
        subscriptions.forEach { it.unsubscribe() }
        subscriptions.clear()
        stopWatching()
        closeMenu()
        open = false
        groupCategories.clear()
        // Posted, so it runs once the fix's hooks are gone and Discord's own list comes back without the star.
        main.post {
            showServerListAgain()
            ChannelListParts.refreshList()
        }
    }

    // region server list

    private fun patchServerList(patcher: FixPatcher) {
        patcher.patch(
            WidgetGuildListAdapter::class.java.getDeclaredMethod("setItems", List::class.java, java.lang.Boolean.TYPE),
            // At the highest priority, so before other plugins' hooks: HideServers remembers the list by position.
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    adapter = WeakReference(param.thisObject as WidgetGuildListAdapter)
                    @Suppress("UNCHECKED_CAST")
                    val given = param.args[0] as List<GuildListItem>
                    // HideServers gives the list back as it got it, with the star: Discord's own is used again then.
                    val items = if (given.any { isStar(it) }) discordItems ?: given.filterNot { isStar(it) } else given
                    discordItems = items
                    try {
                        param.args[0] = withStar(items)
                    } catch (e: Throwable) {
                        owner.logger.error("Couldn't add Favorites to the server list", e)
                    }
                }
            },
        )

        patcher.patch(
            GuildListViewHolder.GuildViewHolder::class.java.getDeclaredMethod("configure", GuildListItem.GuildItem::class.java),
            Hook { call -> drawStar(call.thisObject as GuildListViewHolder.GuildViewHolder, call.args[0] as GuildListItem.GuildItem) },
        )

        patcher.patch(
            WidgetGuildsList::class.java.getDeclaredMethod("onItemClicked", View::class.java, GuildListItem::class.java),
            PreHook { call ->
                val item = call.args[1] as GuildListItem
                if (isStar(item)) {
                    call.result = null
                    if (open) {
                        StoreStream.getNavigation().setNavigationPanelAction(StoreNavigation.PanelAction.CLOSE)
                    } else {
                        setOpen(true)
                    }
                } else if (open && (item is GuildListItem.GuildItem || item is GuildListItem.FriendsItem || item is GuildListItem.PrivateChannelItem)) {
                    // Discord thinks that server is still selected, so tapping it changes nothing on its side.
                    setOpen(false)
                }
            },
        )

        patcher.patch(
            WidgetGuildsList::class.java.getDeclaredMethod("onItemLongPressed", View::class.java, GuildListItem::class.java),
            PreHook { call ->
                if (!isStar(call.args[1] as GuildListItem)) return@PreHook
                call.result = null
                val view = call.args[0] as View
                val spot = IntArray(2).also { view.getLocationInWindow(it) }
                showMenu(view, spot[0] + ThemeUi.dp(view.context, 64), spot[1])
            },
        )

        // The star can't be dragged, and nothing can be dropped on it (that would make a folder with it).
        patcher.patch(
            GuildListViewHolder.GuildViewHolder::class.java.getDeclaredMethod("canDrag"),
            Hook { call -> if ((call.thisObject as RecyclerView.ViewHolder).itemId == GUILD_ID) call.result = false },
        )
        patcher.patch(
            WidgetGuildListAdapter::class.java.getDeclaredMethod("onMove", RecyclerView::class.java, RecyclerView.ViewHolder::class.java, RecyclerView.ViewHolder::class.java),
            PreHook { call ->
                if ((call.args[1] as RecyclerView.ViewHolder).itemId == GUILD_ID || (call.args[2] as RecyclerView.ViewHolder).itemId == GUILD_ID) {
                    call.result = false
                }
            },
        )
    }

    private fun isStar(item: GuildListItem) = item is GuildListItem.GuildItem && item.guild.id == GUILD_ID

    /** Discord's server list with the star right under the Direct Messages button, and selected while open. */
    private fun withStar(items: List<GuildListItem>): List<GuildListItem> {
        val favorites = if (owner.serverShown()) favoriteGroups() else emptyList()
        if (favorites.isEmpty()) {
            if (open) main.post { setOpen(false) }
            return items
        }
        val dmButton = items.indexOfFirst { it is GuildListItem.FriendsItem }
        if (dmButton < 0) {
            return items
        }

        val mentions = mentionCounts()
        val threads = threadsOf(favorites, mentions)
        var mentionTotal = 0
        var unread = false
        for (group in favorites) {
            for (channel in group.channels) {
                mentionTotal += mentions[channel.k()] ?: 0
                val muted = isMuted(channel.i(), channel.k())
                if (!unread && !muted && channel.k() in unreadChannels) unread = true
                for (thread in threads[channel.k()] ?: continue) {
                    mentionTotal += mentions[thread.k()] ?: 0
                    if (!unread && !muted && thread.k() in unreadChannels && !isThreadMuted(thread.k())) unread = true
                }
            }
        }
        val star = GuildListItem.GuildItem(
            pseudoGuild, mentionTotal, false, unread, open, null, false, false, false, null, null, false, false, false, false,
        )

        val result = ArrayList<GuildListItem>(items.size + 1)
        for (item in items) result.add(if (open) unselected(item) else item)
        result.add(dmButton + 1, star)
        return result
    }

    /** [item] drawn as not selected: while Favorites is open, Discord's selected server isn't shown as selected. */
    private fun unselected(item: GuildListItem): GuildListItem = when {
        item is GuildListItem.FriendsItem && item.isSelected -> GuildListItem.FriendsItem(false)
        item is GuildListItem.GuildItem && item.isSelected -> GuildListItem.GuildItem(
            item.guild, item.mentionCount, item.isLurkingGuild, item.isUnread, false, item.folderId,
            item.isConnectedToVoice, item.hasOngoingApplicationStream, item.isTargetedForFolderCreation,
            item.isLastGuildInFolder, item.applicationStatus, item.isPendingGuild, item.hasActiveStageChannel,
            item.isConnectedToStageChannel, item.hasActiveScheduledEvent,
        )
        item is GuildListItem.FolderItem && item.isAnyGuildSelected -> GuildListItem.FolderItem(
            item.folderId, item.color, item.name, item.isOpen, item.guilds, false, item.isAnyGuildConnectedToVoice,
            item.isAnyGuildConnectedToStageChannel, item.mentionCount, item.isUnread, item.isTargetedForFolderAddition,
        )
        else -> item
    }

    /**
     * The star icon over the server icon's background (Discord draws a server without an icon as its initials on a
     * circle, or on its blurple squircle when selected). View holders are reused, so other servers hide it again.
     */
    private fun drawStar(holder: GuildListViewHolder.GuildViewHolder, item: GuildListItem.GuildItem) {
        val itemView = holder.itemView
        val wrap = itemView.findViewById<FrameLayout>(Utils.getResId("guilds_item_avatar_wrap", "id")) ?: return
        var star = wrap.findViewWithTag<ImageView>(STAR_TAG)
        if (item.guild.id != GUILD_ID) {
            star?.visibility = View.GONE
            return
        }
        val context = itemView.context
        if (star == null) {
            star = ImageView(context).apply { tag = STAR_TAG }
            Utils.getResId("ic_star_24dp", "drawable").takeIf { it != 0 }?.let { star.setImageResource(it) }
            val size = ThemeUi.dp(context, 24)
            wrap.addView(star, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        }
        star.visibility = View.VISIBLE
        val tint = if (item.isSelected) {
            ContextCompat.getColor(context, Utils.getResId("white", "color"))
        } else {
            ThemeUi.color(context, "colorHeaderPrimary", 0xFFDCDDDE.toInt())
        }
        star.setColorFilter(tint, PorterDuff.Mode.SRC_IN)
        itemView.findViewById<TextView>(Utils.getResId("guilds_item_avatar_text", "id"))?.text = null
    }

    /** Gives the server list Discord's last items again, so the star is added, moved or removed. */
    private fun showServerListAgain() {
        val list = adapter?.get() ?: return
        val items = discordItems ?: return
        try {
            list.setItems(items, true)
        } catch (e: Throwable) {
            owner.logger.error("Couldn't refresh the server list", e)
        }
    }

    // endregion

    // region channel list

    private fun patchChannelList(patcher: FixPatcher) {
        // Tapping the Favorites header opens the same menu as holding the star (Discord's would open the server's).
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            Hook { call ->
                if (!open) return@Hook
                val root = (call.thisObject as WidgetChannelsList).view ?: return@Hook
                val header = root.findViewById<View>(Utils.getResId("channels_list_header", "id")) ?: return@Hook
                header.setOnClickListener { view ->
                    val spot = IntArray(2).also { view.getLocationInWindow(it) }
                    showMenu(view, spot[0] + ThemeUi.dp(view.context, 16), spot[1] + view.height)
                }
            },
        )

        // The categories here collapse here, not in Discord's store (they aren't real categories of a server).
        patcher.patch(
            StoreCollapsedChannelCategories::class.java.getDeclaredMethod("setCollapsedCategory", java.lang.Long.TYPE, java.lang.Long.TYPE, java.lang.Boolean.TYPE),
            PreHook { call ->
                val guildId = call.args[0] as Long
                val id = call.args[1] as Long
                if (!open || (id != guildId && guildId != GUILD_ID)) return@PreHook
                call.result = null
                owner.setServerCollapsed(id, call.args[2] as Boolean)
                ChannelListParts.refreshList()
            },
        )
    }

    /** Whether [category] is one of the made-up categories shown here. */
    fun isServerCategory(category: Channel) = open && (category.k() == category.i() || category.i() == GUILD_ID)

    /** The channel list of Favorites, made from Discord's [model] for the selected server; null if there are none. */
    fun channelList(model: WidgetChannelListModel): WidgetChannelListModel? {
        val favorites = favoriteGroups()
        if (favorites.isEmpty()) {
            main.post { setOpen(false) }
            return null
        }
        val selected = StoreStream.getChannelsSelected().id
        val mentions = mentionCounts()
        val threads = threadsOf(favorites, mentions)
        val serverRows = HashMap<Long, ServerRows>()
        val voiceChannels = HashMap<Long, Long>()

        val people = HashSet<Long>()
        val presences = if (favorites.any { group -> group.channels.any { it.i() == 0L } }) presences() else emptyMap<Long, Presence>()

        val items = ArrayList<ChannelListItem>()
        for (group in favorites) {
            val collapsed = owner.isServerCollapsed(group.id)
            items.add(ChannelListItemCategory(categoryOf(group), collapsed, false, false))
            for (channel in group.channels) {
                val id = channel.k()
                val guildId = channel.i()
                val muted = isMuted(guildId, id)
                val mentionCount = mentions[id] ?: 0
                if (guildId == 0L) {
                    // Every unread message in a DM counts as a mention.
                    if (collapsed && id != selected && (mentionCount == 0 || muted)) continue
                    // Null in a group.
                    val person = ChannelUtils.a(channel)?.id
                    if (person != null) people.add(person)
                    val presence = person?.let { presences[it] } as? Presence
                    val streaming = person != null && StoreStream.getApplicationStreaming().streamsByUser.containsKey(person)
                    items.add(ChannelListItemPrivate(channel, presence, id == selected, mentionCount, streaming, muted))
                    continue
                }
                val unread = id in unreadChannels && !muted
                val threadRows = threadRows(threads[id], id == selected, collapsed || muted, selected, mentions)
                val rows = serverRows.getOrPut(guildId) { ServerRows(guildId, unreadChannels, mentions) }
                val isVoice = channel.D() in VOICE_TYPES
                if (isVoice) voiceChannels[id] = guildId
                // A collapsed category still shows its selected and unread channels, and the voice channels someone's
                // in, like Discord's own.
                val stays = if (isVoice) rows.isBusy(channel) else unread || mentionCount > 0 || threadRows.isNotEmpty()
                if (collapsed && id != selected && !stays) continue
                items.add(rows.of(channel) ?: continue)
                items.addAll(threadRows)
                items.addAll(rows.peopleUnder(channel))
            }
        }
        watchPeople(people)
        watchVoice(voiceChannels)
        // Keeps the list's last rows clear of the bottom navigation, like Discord's own list.
        if (model.items.any { it is ChannelListBottomNavSpaceItem }) items.add(ChannelListBottomNavSpaceItem(GUILD_ID))
        return model.copy(pseudoGuild, items, true, false, false, emptyList())
    }

    private fun presences(): Map<*, *> = try {
        presencesGetter?.invoke(StoreStream.getPresences()) as? Map<*, *>
    } catch (e: Throwable) {
        owner.logger.warn("Couldn't read the status of your favorite DMs: $e")
        null
    } ?: emptyMap<Long, Presence>()

    /** Keeps the status in the DMs of [people] up to date, which Discord's list of a server doesn't. */
    private fun watchPeople(people: Set<Long>) {
        if (people == watchedPeople) return
        watchedPeople = people
        peopleWatch?.unsubscribe()
        peopleWatch = if (people.isEmpty()) {
            null
        } else {
            StoreStream.getPresences().observePresencesForUsers(people).subscribe { refreshSoon() }
        }
    }

    /**
     * Keeps who's in [channels] (voice and stage channels, with their server) up to date. Only these are followed:
     * people join and leave the voice channels of big servers all the time.
     */
    private fun watchVoice(channels: Map<Long, Long>) {
        if (channels == watchedVoice) return
        watchedVoice = channels
        for (watch in voiceWatches) watch.unsubscribe()
        voiceWatches.clear()
        for ((id, guildId) in channels) {
            voiceWatches.add(StoreStream.getVoiceStates().observe(guildId, id).subscribe { refreshVoiceSoon() })
        }
        for (guildId in HashSet(channels.values)) {
            voiceWatches.add(StoreStream.getApplicationStreaming().observeStreamsForGuild(guildId).subscribe { refreshVoiceSoon() })
        }
    }

    /**
     * The threads to list under the channels of [groups], by channel, in Discord's order: the active ones you're in,
     * and the one that's open.
     */
    private fun threadsOf(groups: List<Group>, mentions: Map<Long, Int>): Map<Long, Collection<Channel>> {
        val parents = HashSet<Long>()
        for (group in groups) for (channel in group.channels) parents.add(channel.k())
        val joined = HashMap<Long, MutableMap<Long, StoreThreadsActiveJoined.ActiveJoinedThread>>()
        for ((id, thread) in joinedThreads) {
            val parent = thread.channel.u()
            if (parent in parents) joined.getOrPut(parent) { HashMap() }[id] = thread
        }
        val selected = StoreStream.getChannelsSelected().selectedChannel
        return ThreadUtils.INSTANCE.sortThreadsForChannelList(InactiveThreads.listed(joined, mentions, unreadChannels), selected)
    }

    /**
     * The rows of a channel's [threads], with the line that joins them to it. With [onlyNew] (its category is
     * collapsed, or the channel is muted) they're only the unread ones, unless the channel or a thread of it is open.
     */
    private fun threadRows(
        threads: Collection<Channel>?,
        channelOpen: Boolean,
        onlyNew: Boolean,
        selected: Long,
        mentions: Map<Long, Int>,
    ): List<ChannelListItemThread> {
        if (threads == null || threads.isEmpty()) return emptyList()
        val permissions = StoreStream.getPermissions().permissionsByChannel
        val all = !onlyNew || channelOpen || threads.any { it.k() == selected }
        val rows = ArrayList<ChannelListItemThread>()
        for (thread in threads) {
            val id = thread.k()
            if (!PermissionUtils.INSTANCE.hasAccess(thread, permissions[id])) continue
            val muted = isThreadMuted(id)
            val unread = id in unreadChannels
            val mentionCount = mentions[id] ?: 0
            if (!all && (!unread || muted) && mentionCount == 0) continue
            rows.add(ChannelListItemThread(thread, id == selected, mentionCount, unread, false, muted))
        }
        var at = 0
        while (at < rows.size) {
            rows[at].spineType = when {
                rows.size == 1 -> WidgetChannelListModel.ThreadSpineType.Single.INSTANCE
                at == 0 -> WidgetChannelListModel.ThreadSpineType.Start.INSTANCE
                at == rows.size - 1 -> WidgetChannelListModel.ThreadSpineType.End.INSTANCE
                else -> WidgetChannelListModel.ThreadSpineType.Middle.INSTANCE
            }
            at++
        }
        return rows
    }

    /** A made-up category named after [group], for Discord's own category row. */
    private fun categoryOf(group: Group): Channel {
        groupCategories[group.id]?.takeIf { it.first == group.name }?.let { return it.second }
        val json = JSONObject()
            .put("id", group.id.toString())
            .put("guild_id", group.guildId.toString())
            .put("type", CATEGORY)
            .put("name", group.name)
            .put("position", 0)
        return GsonUtils.gsonRestApi.fromJson(json.toString(), Channel::class.java).also { groupCategories[group.id] = group.name to it }
    }

    // endregion

    // region favorites

    /**
     * The favorite channels you can see: first the DMs, then by server, in the server list's order, then the ones in the
     * account's categories of favorites, DMs too ([FavoriteLayout]). Each group has them in the order newer
     * Discord's Favorites does, with voice channels last. The ones without a place there (pinned, just added, or only
     * on this device) come after those in their server's group, in its channel list's order: channels without a
     * category first, then by category, text channels before voice ones.
     */
    private fun favoriteGroups(): List<Group> {
        val byGuild = shownIds()
        if (byGuild.isEmpty()) return emptyList()
        val channels = StoreStream.getChannels()
        val permissions = StoreStream.getPermissions().permissionsByChannel
        // DMs are kept under server 0.
        val order = arrayListOf(0L)
        try {
            order.addAll(StoreStream.getGuildsSorted().orderedGuilds.keys)
        } catch (_: Throwable) {
        }
        for (guildId in byGuild.keys) if (guildId !in order) order.add(guildId)
        val layout = FavoriteList.layout()
        val places = layout.places

        val result = ArrayList<Group>()
        val grouped = HashMap<Long, MutableList<Channel>>()
        fun voiceLast(channel: Channel) = if (channel.D() in VOICE_TYPES) 1 else 0
        val asPlaced = compareBy<Channel>({ voiceLast(it) }, { places[it.k()]?.position })
        for (guildId in order) {
            val ids = byGuild[guildId] ?: continue
            val visible = ArrayList<Channel>()
            ids.mapNotNull { channels.getChannel(it) }.filter {
                if (guildId == 0L) {
                    it.D() in DM_TYPES
                } else {
                    it.D() in FAVORABLE_TYPES && ((permissions[it.k()] ?: 0L) and VIEW_CHANNEL) != 0L
                }
            }.forEach {
                val category = places[it.k()]?.category ?: 0L
                if (category == 0L) visible.add(it) else grouped.getOrPut(category) { ArrayList() }.add(it)
            }
            if (visible.isEmpty()) continue
            fun categoryPosition(channel: Channel): Int {
                val parent = channel.u()
                return if (parent == 0L) -1 else channels.getChannel(parent)?.w() ?: -1
            }
            val (placed, others) = visible.partition { places.containsKey(it.k()) }
            val sorted = placed.sortedWith(asPlaced) + others.sortedWith(
                compareBy<Channel>({ categoryPosition(it) }, { voiceLast(it) }, { it.w() }, { it.k() }),
            )
            result.add(
                if (guildId == 0L) {
                    Group(DMS_ID, GUILD_ID, "Direct Messages", sorted)
                } else {
                    Group(guildId, guildId, StoreStream.getGuilds().getGuild(guildId)?.name ?: "Server", sorted)
                },
            )
        }
        for (category in layout.categories) {
            val inside = grouped[category.id] ?: continue
            result.add(Group(category.id, GUILD_ID, category.name, inside.sortedWith(asPlaced)))
        }
        return result
    }

    private fun isFavorite(channel: Channel): Boolean {
        val guildId = channel.i()
        if (guildId == 0L) return channel.D() in DM_TYPES && FavoriteList.isFavorite(channel.k())
        if (isListed(guildId, channel.k())) return true
        // A thread opened from a listed channel.
        val parent = channel.u()
        return channel.D() in THREAD_TYPES && parent != 0L && isListed(guildId, parent)
    }

    private fun isListed(guildId: Long, channelId: Long) =
        FavoriteList.isFavorite(channelId) || (owner.serverShowsPins() && ChannelListParts.isPinned(guildId, channelId))

    /**
     * The ids of the channels listed here by server (DMs under 0): the favorites, and with the option the pinned
     * channels too.
     */
    private fun shownIds(): Map<Long, Set<Long>> {
        val favorites = FavoriteList.byGuild()
        if (!owner.serverShowsPins()) return favorites
        val pinned = ChannelListParts.pinnedByGuild()
        if (pinned.isEmpty()) return favorites
        val merged = HashMap<Long, Set<Long>>(favorites)
        for ((guildId, ids) in pinned) merged[guildId] = (favorites[guildId] ?: emptySet()) + ids
        return merged
    }

    private fun isMuted(guildId: Long, channelId: Long): Boolean = try {
        StoreStream.getUserGuildSettings().guildSettings[guildId]?.getChannelOverride(channelId)?.isMuted == true
    } catch (_: Throwable) {
        false
    }

    private fun isThreadMuted(threadId: Long) = joinedThreads[threadId]?.muted == true

    private fun mentionCounts(): Map<Long, Int> = try {
        StoreStream.getMentions().mentionCounts
    } catch (_: Throwable) {
        emptyMap()
    }

    // endregion

    // region open and refresh

    /** Another server or the direct messages are opened without the server list. */
    fun leave() = setOpen(false)

    private fun setOpen(value: Boolean) {
        if (open == value) return
        open = value
        if (value) lastSelectedChannel = StoreStream.getChannelsSelected().id else stopWatching()
        showServerListAgain()
        ChannelListParts.refreshList()
    }

    /** Stops following what's only shown while Favorites is open. */
    private fun stopWatching() {
        watchPeople(emptySet())
        watchVoice(emptyMap())
    }

    /** Someone joined, left, muted or started streaming: only their rows change, and nothing in the server list. */
    private val refreshVoice = Runnable {
        voiceRefreshPending = false
        if (open) ChannelListParts.refreshList(redraw = false)
    }

    @Volatile private var voiceRefreshPending = false

    /** At most once every 200 ms, like Discord's own list. It never waits for a busy call to calm down. */
    private fun refreshVoiceSoon() {
        if (voiceRefreshPending) return
        voiceRefreshPending = true
        main.postDelayed(refreshVoice, 200L)
    }

    private val refresh = Runnable {
        showServerListAgain()
        if (open) ChannelListParts.refreshList()
    }

    /** The favorites list changed (loaded, saved, or changed on another device). */
    fun favoritesChanged() = refreshSoon()

    /** Redraws the star (and Favorites' channels while open) soon, once for a burst of store updates. */
    private fun refreshSoon() {
        main.removeCallbacks(refresh)
        main.postDelayed(refresh, 150L)
    }

    /** Unreads, mentions and favorites of other servers don't update the server or channel list here by themselves. */
    private fun watchStores() {
        subscriptions.add(
            StoreStream.getReadStates().unreadChannelIds.subscribe {
                unreadChannels = this ?: emptySet()
                refreshSoon()
            },
        )
        // This store has no static getter, and from Kotlin StoreStream.Companion is the class, so the field is read.
        val stores = StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion
        subscriptions.add(
            stores.threadsActiveJoined.observeAllActiveJoinedThreadsById().subscribe {
                joinedThreads = this ?: emptyMap()
                refreshSoon()
            },
        )
        // Stages and events that start or end, which channels show.
        val live = arrayOf<ObservationDeck.UpdateSource>(stores.stageInstances, stores.guildScheduledEvents)
        subscriptions.add(
            // LATEST, by its name in Discord's app.
            ObservationDeckProvider.get().connectRx(live, false, Emitter.BackpressureMode.n, "FixesFavorites")
                .subscribe { if (open) refreshSoon() },
        )
        // DMs that are closed or opened again.
        subscriptions.add(StoreStream.getChannels().observePrivateChannels().subscribe { refreshSoon() })
        subscriptions.add(StoreStream.getMentions().observeMentionCounts().subscribe { refreshSoon() })
        subscriptions.add(StoreStream.getUserGuildSettings().observeGuildSettings().subscribe { refreshSoon() })
        subscriptions.add(StoreStream.getVoiceChannelSelected().observeSelectedVoiceChannelId().subscribe { if (open) refreshSoon() })
        subscriptions.add(
            StoreStream.getChannelsSelected().observeSelectedChannel().subscribe {
                val channel = this
                main.post {
                    val id = channel?.k() ?: 0L
                    if (id == lastSelectedChannel) return@post
                    lastSelectedChannel = id
                    // Another server's channel or a DM was opened from elsewhere: Favorites is left, like on newer Discord.
                    if (open && channel != null && !isFavorite(channel)) setOpen(false) else if (open) refreshSoon()
                }
            },
        )
    }

    // endregion

    // region menu

    /**
     * Discord's server long-press menu (its card, header and red Leave Server row) at [x], [y] in the window, with
     * Hide Favorites and Reset Favorites. A tap outside closes it.
     */
    private fun showMenu(anchor: View, x: Int, y: Int) {
        closeMenu()
        val activity = ChannelListParts.activityOf(anchor.context) ?: return
        val root = activity.window.decorView.rootView as? ViewGroup ?: return
        val layout = Utils.getResId("widget_guild_context_menu", "layout")
        val leaveId = Utils.getResId("guild_context_menu_leave_guild", "id")
        val inflater = LayoutInflater.from(activity)

        val card = inflater.inflate(layout, root, false) as ViewGroup
        card.visibility = View.VISIBLE
        card.findViewById<TextView>(Utils.getResId("guild_context_menu_header", "id"))?.text = "Favorites"
        val hide = card.findViewById<TextView>(leaveId) ?: return
        val rows = hide.parent as ViewGroup
        for (name in listOf("guild_context_menu_mark_as_read", "guild_context_menu_notifications", "guild_context_menu_more_options")) {
            rows.findViewById<View>(Utils.getResId(name, "id"))?.let { rows.removeView(it) }
        }
        val reset = (inflater.inflate(layout, root, false) as ViewGroup).findViewById<TextView>(leaveId) ?: return
        (reset.parent as ViewGroup).removeView(reset)
        reset.id = View.generateViewId()
        rows.addView(reset)

        // Discord's own eye drawn fully white (its ic_visibility_off_* copies are 60% white, so they'd tint darker).
        redRow(hide, "Hide Favorites", "design_ic_visibility_off")
        redRow(reset, "Reset Favorites", "ic_delete_24dp")
        hide.setOnClickListener {
            closeMenu()
            owner.hideServer()
        }
        reset.setOnClickListener {
            closeMenu()
            confirmReset(activity)
        }

        val overlay = FrameLayout(activity)
        overlay.setOnClickListener { closeMenu() }
        overlay.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(overlay, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        menu = WeakReference(overlay)
        card.x = x.toFloat()
        card.y = y.toFloat()
        // Kept on screen once its size is known.
        card.post {
            val margin = ThemeUi.dp(activity, 16)
            card.x = Math.max(0, Math.min(x, root.width - card.width - margin)).toFloat()
            card.y = Math.max(margin, Math.min(y, root.height - card.height - margin * 4)).toFloat()
        }
    }

    private fun redRow(row: TextView, text: String, icon: String) {
        val red = ContextCompat.getColor(row.context, Utils.getResId("status_red", "color"))
        row.text = text
        row.setTextColor(red)
        val drawable = Utils.getResId(icon, "drawable").takeIf { it != 0 }?.let { ContextCompat.getDrawable(row.context, it) }?.mutate()
        drawable?.setTint(red)
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(drawable, null, null, null)
    }

    private fun closeMenu() {
        val overlay = menu?.get() ?: return
        menu = null
        (overlay.parent as? ViewGroup)?.removeView(overlay)
    }

    private fun confirmReset(activity: FragmentActivity) {
        val favorites = FavoriteList.byGuild()
        val count = favorites.values.sumBy { it.size }
        if (count == 0) return
        val dialog = ConfirmDialog()
            .setTitle("Reset Favorites")
            .setDescription(
                "Unfavorite all $count ${if (count == 1) "channel" else "channels"}, DMs included? They're removed " +
                    "from Favorites on all your devices. Pinned channels stay pinned.",
            )
            .setIsDangerous(true)
        dialog.setOnOkListener {
            dialog.dismiss()
            setOpen(false)
            val all = ArrayList<Long>()
            for (ids in favorites.values) all.addAll(ids)
            FavoriteList.set(all, false) { error ->
                if (error != null) Utils.showToast("Couldn't reset your favorites: $error")
            }
        }
        dialog.show(activity.supportFragmentManager, "FixesResetFavorites")
        try {
            activity.supportFragmentManager.executePendingTransactions()
            dialog.okButton.setText("Reset")
        } catch (_: Throwable) {
        }
    }

    // endregion

    companion object {
        /** The star's id in the server list: no real server, folder or Discord list item uses it. */
        const val GUILD_ID = Long.MAX_VALUE - 7

        /** The id of the category with the DMs, next to [FavoriteChannelsFix]'s made-up ones (1 and 2). */
        const val DMS_ID = 3L
        const val STAR_TAG = "fixes_favorites_star"
        const val CATEGORY = 4
        const val VIEW_CHANNEL = 1L shl 10
        val VOICE_TYPES = setOf(2, 13)
        val THREAD_TYPES = setOf(10, 11, 12)

        /** DMs and group DMs. */
        val DM_TYPES = setOf(1, 3)

        /** Text, voice, announcement, stage and forum channels. */
        val FAVORABLE_TYPES = setOf(0, 2, 5, 13, 15)
    }
}
