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
import com.discord.api.guild.GuildMaxVideoChannelUsers
import com.discord.models.guild.Guild
import com.discord.stores.StoreCollapsedChannelCategories
import com.discord.stores.StoreNavigation
import com.discord.stores.StoreStream
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.items.ChannelListBottomNavSpaceItem
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemCategory
import com.discord.widgets.channels.list.items.ChannelListItemTextChannel
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.discord.widgets.guilds.list.GuildListItem
import com.discord.widgets.guilds.list.GuildListViewHolder
import com.discord.widgets.guilds.list.WidgetGuildListAdapter
import com.discord.widgets.guilds.list.WidgetGuildsList
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.ThemeUi
import org.json.JSONArray
import org.json.JSONObject
import rx.Subscription
import java.lang.ref.WeakReference

/**
 * The Favorites server of newer Discord: a star under the Direct Messages button in the server list that shows the
 * favorite channels of every server, each server under its own collapsible category. Holding it (or tapping the
 * Favorites header) offers Hide Favorites and Reset Favorites.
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

    /** Where the star sits in the adapter's list, or -1 when it isn't shown. */
    private var starAt = -1

    @Volatile private var unreadChannels: Set<Long> = emptySet()
    private var lastSelectedChannel = 0L
    private var menu: WeakReference<View>? = null

    /** Each server's made-up category, with the server name it was made with. */
    private val serverCategories = HashMap<Long, Pair<String, Channel>>()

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
        closeMenu()
        open = false
        serverCategories.clear()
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
            PreHook { call ->
                adapter = WeakReference(call.thisObject as WidgetGuildListAdapter)
                @Suppress("UNCHECKED_CAST")
                val items = call.args[0] as List<GuildListItem>
                discordItems = items
                try {
                    call.args[0] = withStar(items)
                } catch (e: Throwable) {
                    starAt = -1
                    owner.logger.error("Couldn't add Favorites to the server list", e)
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
        // Drag results come back as positions in the adapter's list, which has the star in it; Discord's list doesn't.
        patcher.patch(
            WidgetGuildsList::class.java.getDeclaredMethod("onOperation", WidgetGuildListAdapter.Operation::class.java),
            PreHook { call ->
                val at = starAt
                if (at < 0) return@PreHook
                val shifted = withoutStar(call.args[0] as WidgetGuildListAdapter.Operation, at)
                if (shifted == null) call.result = null else call.args[0] = shifted
            },
        )
    }

    private fun isStar(item: GuildListItem) = item is GuildListItem.GuildItem && item.guild.id == GUILD_ID

    /** Discord's server list with the star right under the Direct Messages button, and selected while open. */
    private fun withStar(items: List<GuildListItem>): List<GuildListItem> {
        val favorites = if (owner.serverShown()) favoriteChannels() else emptyMap()
        if (favorites.isEmpty()) {
            starAt = -1
            if (open) main.post { setOpen(false) }
            return items
        }
        val dmButton = items.indexOfFirst { it is GuildListItem.FriendsItem }
        if (dmButton < 0) {
            starAt = -1
            return items
        }

        val mentions = mentionCounts()
        var mentionTotal = 0
        var unread = false
        for ((guildId, channels) in favorites) {
            for (channel in channels) {
                mentionTotal += mentions[channel.k()] ?: 0
                if (!unread && channel.k() in unreadChannels && !isMuted(guildId, channel.k())) unread = true
            }
        }
        val star = GuildListItem.GuildItem(
            pseudoGuild, mentionTotal, false, unread, open, null, false, false, false, null, null, false, false, false, false,
        )

        val result = ArrayList<GuildListItem>(items.size + 1)
        for (item in items) result.add(if (open) unselected(item) else item)
        result.add(dmButton + 1, star)
        starAt = dmButton + 1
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

    /** [operation] with its positions in Discord's list (without the star), or null when it involves the star. */
    private fun withoutStar(operation: WidgetGuildListAdapter.Operation, at: Int): WidgetGuildListAdapter.Operation? {
        fun shift(position: Int) = if (position > at) position - 1 else position
        return when (operation) {
            is WidgetGuildListAdapter.Operation.MoveAbove -> {
                if (operation.fromPosition == at || operation.targetPosition == at) return null
                WidgetGuildListAdapter.Operation.MoveAbove(shift(operation.fromPosition), shift(operation.targetPosition))
            }
            is WidgetGuildListAdapter.Operation.MoveBelow -> {
                if (operation.fromPosition == at || operation.targetPosition == at) return null
                WidgetGuildListAdapter.Operation.MoveBelow(shift(operation.fromPosition), shift(operation.targetPosition))
            }
            is WidgetGuildListAdapter.Operation.TargetOperation -> {
                if (operation.fromPosition == at || operation.targetPosition == at) return null
                WidgetGuildListAdapter.Operation.TargetOperation(shift(operation.fromPosition), shift(operation.targetPosition))
            }
            else -> operation
        }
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

        // Each server's category collapses here, not in Discord's store (it isn't a real category of that server).
        patcher.patch(
            StoreCollapsedChannelCategories::class.java.getDeclaredMethod("setCollapsedCategory", java.lang.Long.TYPE, java.lang.Long.TYPE, java.lang.Boolean.TYPE),
            PreHook { call ->
                val guildId = call.args[0] as Long
                if (!open || call.args[1] as Long != guildId) return@PreHook
                call.result = null
                owner.setServerCollapsed(guildId, call.args[2] as Boolean)
                ChannelListParts.refreshList()
            },
        )
    }

    /** Whether [category] is one of the made-up server categories shown here. */
    fun isServerCategory(category: Channel) = open && category.k() == category.i()

    /** The channel list of Favorites, made from Discord's [model] for the selected server; null if there are none. */
    fun channelList(model: WidgetChannelListModel): WidgetChannelListModel? {
        val favorites = favoriteChannels()
        if (favorites.isEmpty()) {
            main.post { setOpen(false) }
            return null
        }
        val selected = StoreStream.getChannelsSelected().id
        val voice = StoreStream.getVoiceChannelSelected().selectedVoiceChannelId
        val mentions = mentionCounts()
        val permissions = StoreStream.getPermissions().permissionsByChannel
        val voiceStates = try {
            StoreStream.getVoiceStates().get()
        } catch (_: Throwable) {
            emptyMap()
        }

        val items = ArrayList<ChannelListItem>()
        for ((guildId, channels) in favorites) {
            val collapsed = owner.isServerCollapsed(guildId)
            items.add(ChannelListItemCategory(serverCategory(guildId), collapsed, false, false))
            for (channel in channels) {
                val id = channel.k()
                val muted = isMuted(guildId, id)
                val unread = id in unreadChannels && !muted
                val mentionCount = mentions[id] ?: 0
                // A collapsed category still shows its selected and unread channels, like Discord's own.
                if (collapsed && id != selected && !unread && mentionCount == 0) continue
                items.add(
                    if (channel.D() in VOICE_TYPES) {
                        val inside = voiceStates[guildId]?.values?.count { it.a() == id } ?: 0
                        ChannelListItemVoiceChannel(
                            channel, id == selected, id == voice, permissions[id], mentionCount, unread, inside,
                            false, false, false, GuildMaxVideoChannelUsers.Unlimited.INSTANCE, false, false, null,
                        )
                    } else {
                        ChannelListItemTextChannel(channel, id == selected, mentionCount, unread, muted, false, false, false, false)
                    },
                )
            }
        }
        // Keeps the list's last rows clear of the bottom navigation, like Discord's own list.
        if (model.items.any { it is ChannelListBottomNavSpaceItem }) items.add(ChannelListBottomNavSpaceItem(GUILD_ID))
        return model.copy(pseudoGuild, items, true, false, false, emptyList())
    }

    /** A made-up category named after the server, for Discord's own category row. Its id is the server's. */
    private fun serverCategory(guildId: Long): Channel {
        val name = StoreStream.getGuilds().getGuild(guildId)?.name ?: "Server"
        serverCategories[guildId]?.takeIf { it.first == name }?.let { return it.second }
        val json = JSONObject()
            .put("id", guildId.toString())
            .put("guild_id", guildId.toString())
            .put("type", CATEGORY)
            .put("name", name)
            .put("position", 0)
        return GsonUtils.gsonRestApi.fromJson(json.toString(), Channel::class.java).also { serverCategories[guildId] = name to it }
    }

    // endregion

    // region favorites

    /**
     * The favorite channels you can see, by server in the server list's order, each server's in its channel list's
     * order: channels without a category first, then by category, text channels before voice ones.
     */
    private fun favoriteChannels(): Map<Long, List<Channel>> {
        val byGuild = shownIds()
        if (byGuild.isEmpty()) return emptyMap()
        val channels = StoreStream.getChannels()
        val permissions = StoreStream.getPermissions().permissionsByChannel
        val order = ArrayList<Long>()
        try {
            order.addAll(StoreStream.getGuildsSorted().orderedGuilds.keys)
        } catch (_: Throwable) {
        }
        for (guildId in byGuild.keys) if (guildId !in order) order.add(guildId)

        val result = LinkedHashMap<Long, List<Channel>>()
        for (guildId in order) {
            val ids = byGuild[guildId] ?: continue
            val visible = ids.mapNotNull { channels.getChannel(it) }.filter {
                it.D() in FAVORABLE_TYPES && ((permissions[it.k()] ?: 0L) and VIEW_CHANNEL) != 0L
            }
            if (visible.isEmpty()) continue
            fun categoryPosition(channel: Channel): Int {
                val parent = channel.u()
                return if (parent == 0L) -1 else channels.getChannel(parent)?.w() ?: -1
            }
            result[guildId] = visible.sortedWith(
                compareBy<Channel>({ categoryPosition(it) }, { if (it.D() in VOICE_TYPES) 1 else 0 }, { it.w() }, { it.k() }),
            )
        }
        return result
    }

    private fun isFavorite(channel: Channel): Boolean {
        val guildId = channel.i()
        if (guildId == 0L) return false
        if (isListed(guildId, channel.k())) return true
        // A thread opened from a listed channel.
        val parent = channel.u()
        return channel.D() in THREAD_TYPES && parent != 0L && isListed(guildId, parent)
    }

    private fun isListed(guildId: Long, channelId: Long) =
        FavoriteList.isFavorite(channelId) || (owner.serverShowsPins() && ChannelListParts.isPinned(guildId, channelId))

    /** The ids of the channels listed here by server: the favorites, and with the option the pinned channels too. */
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

    private fun mentionCounts(): Map<Long, Int> = try {
        StoreStream.getMentions().mentionCounts
    } catch (_: Throwable) {
        emptyMap()
    }

    // endregion

    // region open and refresh

    private fun setOpen(value: Boolean) {
        if (open == value) return
        open = value
        if (value) lastSelectedChannel = StoreStream.getChannelsSelected().id
        showServerListAgain()
        ChannelListParts.refreshList()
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
                "Unfavorite all $count ${if (count == 1) "channel" else "channels"}? They're removed from Favorites " +
                    "on all your devices. Pinned channels stay pinned.",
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

    private companion object {
        /** The star's id in the server list: no real server, folder or Discord list item uses it. */
        const val GUILD_ID = Long.MAX_VALUE - 7
        const val STAR_TAG = "fixes_favorites_star"
        const val CATEGORY = 4
        const val VIEW_CHANNEL = 1L shl 10
        val VOICE_TYPES = setOf(2, 13)
        val THREAD_TYPES = setOf(10, 11, 12)

        /** Text, voice, announcement, stage and forum channels. */
        val FAVORABLE_TYPES = setOf(0, 2, 5, 13, 15)
    }
}
