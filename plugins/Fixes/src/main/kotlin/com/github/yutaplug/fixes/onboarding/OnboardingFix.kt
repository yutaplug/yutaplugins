package com.github.yutaplug.fixes.onboarding

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.aliucord.PluginManager
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.channel.Channel
import com.discord.models.guild.Guild
import com.discord.stores.StoreReadStates
import com.discord.stores.StoreStream
import com.discord.views.CheckedSetting
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.discord.widgets.channels.list.items.ChannelListBottomNavSpaceItem
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemCategory
import com.discord.widgets.channels.list.items.ChannelListItemEventsSeparator
import com.discord.widgets.channels.list.items.ChannelListItemStageAudienceCount
import com.discord.widgets.channels.list.items.ChannelListItemStageVoiceChannel
import com.discord.widgets.channels.list.items.ChannelListItemTextChannel
import com.discord.widgets.channels.list.items.ChannelListItemThread
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.discord.widgets.channels.list.items.ChannelListItemVoiceUser
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheet
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheetViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.channellist.FavoriteList
import de.robv.android.xposed.XC_MethodHook

/**
 * Newer Discord's onboarding and channel browsing. A community server's channel list gets a Channels & Roles row when
 * the server has onboarding questions, or a Browse Channels one while Show All Channels is off. It opens
 * [ChannelsPage]. With Show All Channels off, the list hides the channels you don't follow ([FollowedChannels]). A
 * server with onboarding asks its questions when you open it soon after joining ([JoinQuestionsPage]), and when you try
 * to talk before answering them ([ChatGate]).
 *
 * A channel you don't follow still shows while it's open, you're in its call, it mentions you, it's a favorite, or one
 * of its threads is in the list. So do the channels you have no access to that the ShowHiddenChannels plugin adds: they
 * can't be followed.
 */
internal class OnboardingFix :
    Fix(
        "Onboarding",
        "Onboarding and Browse Channels",
        "Community servers with questions get a Channels & Roles row in their channel list, where you answer them and " +
            "pick the channels and categories you want to see. Servers also ask their questions when you join. In other " +
            "community servers, tap the server's name and turn off Show All Channels to get a Browse Channels row. Turn " +
            "it on to see every channel again. While some are hidden, holding a channel or category can unfollow it too.",
        // Which servers hide channels only comes when Discord connects.
        requiresRestart = true,
    ) {
    override val alsoReplaces get() = listOf("ChannelBrowser", "FixOnboardingFork")

    lateinit var followed: FollowedChannels
        private set
    private var gate: ChatGate? = null

    private val sheetSwitchId = View.generateViewId()
    private val followRowId = View.generateViewId()

    /** Servers whose onboarding was looked at since the app started. Only touched on the main thread. */
    private val checkedServers = HashSet<Long>()

    override fun start(context: Context) {
        followed = FollowedChannels(settings, logger)
        current = this
        followed.start()
        gate = ChatGate(logger).also { it.start(patcher) }
        patchRowHolder()
        ChannelListParts.watchList(patcher)
        ChannelListParts.themeLines(patcher)

        // Before Favorite channels (default priority), which then puts favorites on top of what's left.
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            object : XC_MethodHook(PRIORITY_DEFAULT + 50) {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val model = param.args[0] as WidgetChannelListModel
                    if (!model.isGuildSelected) return
                    val guild = model.selectedGuild ?: return
                    if (!ServerChannels.canBrowse(guild)) return
                    try {
                        param.args[0] = changed(model, guild)
                        if (ServerChannels.hasOnboarding(guild)) askWhenNew(guild.id)
                    } catch (e: Throwable) {
                        logger.error("Couldn't change the channel list", e)
                    }
                }
            },
        )

        // Hidden channels don't make their server unread. Discord works out what's unread at most once a second.
        patcher.patch(
            StoreReadStates::class.java.declaredMethods.first { it.name == "computeUnreadIds" },
            PreHook { call ->
                val hiding = followed.hidingServers()
                if (hiding.isEmpty()) return@PreHook
                @Suppress("UNCHECKED_CAST")
                withoutHidden(call.args[5] as Map<Long, Long>, call.args[1] as Map<Long, Channel>, hiding)?.let { call.args[5] = it }
            },
        )

        patcher.patch(
            WidgetGuildProfileSheet::class.java.getDeclaredMethod("configureUI", WidgetGuildProfileSheetViewModel.ViewState.Loaded::class.java),
            Hook { call ->
                try {
                    val guildId = (call.args[0] as WidgetGuildProfileSheetViewModel.ViewState.Loaded).guildId
                    showAllSwitch(call.thisObject as WidgetGuildProfileSheet, guildId)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Show All Channels to the server sheet", e)
                }
            },
        )

        patcher.patch(
            WidgetChannelsListItemChannelActions::class.java
                .getDeclaredMethod("configureUI", WidgetChannelsListItemChannelActions.Model::class.java),
            Hook { call ->
                val channel = (call.args[0] as? WidgetChannelsListItemChannelActions.Model ?: return@Hook).channel
                try {
                    followRow(call.thisObject as WidgetChannelsListItemChannelActions, channel)
                } catch (e: Throwable) {
                    logger.error("Couldn't add following to the channel's menu", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        followed.stop()
        gate?.stop()
        gate = null
        if (current === this) current = null
        checkedServers.clear()
        ChannelListParts.refreshList()
    }

    /**
     * Makes the row's view. Stays for good once added: when the fix is turned off, the list can still ask for the row
     * until it's drawn again, and Discord throws for a type it doesn't know.
     */
    private fun patchRowHolder() {
        if (rowPatched) return
        rowPatched = true
        patcher.api.patch(
            WidgetChannelsListAdapter::class.java.getDeclaredMethod("onCreateViewHolder", ViewGroup::class.java, Integer.TYPE),
            PreHook { call ->
                if (call.args[1] == BrowseItem.TYPE) call.result = BrowseRow(call.thisObject as WidgetChannelsListAdapter)
            },
        )
    }

    // region channel list

    private fun changed(model: WidgetChannelListModel, guild: Guild): WidgetChannelListModel {
        val hides = followed.hidesOthers(guild.id)
        // As in newer Discord: no row without questions while every channel shows.
        if (!hides && !ServerChannels.hasQuestions(guild)) return model
        val shown = if (hides) onlyFollowed(model.items, guild.id) else model.items
        var at = 0
        while (at < shown.size && !isChannelRow(shown[at]) && shown[at] !is ChannelListBottomNavSpaceItem) at++
        // Discord's own line, under its Events row, goes under this row instead.
        val hasLine = at > 0 && shown[at - 1] is ChannelListItemEventsSeparator
        if (hasLine) at--
        val items = ArrayList<ChannelListItem>(shown.size + 2)
        items.addAll(shown.subList(0, at))
        items.add(BrowseItem(guild.id, ServerChannels.pageTitle(guild)))
        if (!hasLine) items.add(line())
        items.addAll(shown.subList(at, shown.size))
        return ChannelListParts.withItems(model, items)
    }

    private fun onlyFollowed(items: List<ChannelListItem>, guildId: Long): List<ChannelListItem> {
        val followedIds = followed.followedIn(guildId)
        val favorites = FavoriteList.byGuild()[guildId] ?: emptySet()
        val mentions = StoreStream.getMentions().mentionCounts
        val openId = StoreStream.getChannelsSelected().id
        val callId = StoreStream.getVoiceChannelSelected().selectedVoiceChannelId
        val permissions = StoreStream.getPermissions().permissionsByChannel
        val all = StoreStream.getChannels().getChannelsForGuild(guildId)

        val channels = HashSet<Long>()
        val categories = HashSet<Long>()
        val noAccess = HashSet<Long>()
        // From all the channels, not the rows: a collapsed category has no rows but still shows.
        for (channel in all.values) {
            if (!ServerChannels.canSee(channel, permissions)) continue
            val id = channel.k()
            val shown = id in followedIds || channel.u() in followedIds || id == openId || id == callId ||
                id in favorites || (mentions[id] ?: 0) > 0
            if (!shown) continue
            channels.add(id)
            categories.add(channel.u())
        }
        for (item in items) {
            if (item !is ChannelListItemThread) continue
            val parent = all[item.channel.u()] ?: continue
            channels.add(parent.k())
            categories.add(parent.u())
        }
        if (showsNoAccess()) {
            for (channel in all.values) {
                if (!ServerChannels.isListed(channel) || ServerChannels.canSee(channel, permissions)) continue
                // Only those with a row: the plugin leaves some out, and collapsed categories have none.
                channels.add(channel.k())
                noAccess.add(channel.u())
            }
            for (item in items) {
                // Without its rows, a collapsed category would be gone and couldn't be opened again.
                if (item is ChannelListItemCategory && item.isCollapsed && item.channel.k() in noAccess) categories.add(item.channel.k())
                val owner = ownerOf(item) ?: continue
                val channel = all[owner] ?: continue
                if (channel.u() in noAccess && !ServerChannels.canSee(channel, permissions)) categories.add(channel.u())
            }
        }
        return items.filter { item ->
            if (item is ChannelListItemCategory) {
                item.channel.k() in categories || item.channel.k() in followedIds
            } else {
                val owner = ownerOf(item)
                owner == null || owner in channels
            }
        }
    }

    /** Whether X1nto's plugin is on, which lists the channels you have no access to. */
    private fun showsNoAccess() =
        PluginManager.plugins.containsKey("ShowHiddenChannels") && PluginManager.isPluginEnabled("ShowHiddenChannels")

    /** The channel a row belongs to, also for the people in a call; null for rows that aren't a channel's. */
    private fun ownerOf(item: ChannelListItem): Long? = when (item) {
        is ChannelListItemTextChannel -> item.channel.k()
        is ChannelListItemThread -> item.channel.u()
        is ChannelListItemVoiceChannel -> item.channel.k()
        is ChannelListItemVoiceUser -> item.channel.k()
        is ChannelListItemStageVoiceChannel -> item.channel.k()
        is ChannelListItemStageAudienceCount -> item.channel.k()
        else -> null
    }

    private fun isChannelRow(item: ChannelListItem) = item is ChannelListItemCategory || ownerOf(item) != null

    /** The line under Discord's Events row, with its own key, as the list may have others. */
    private fun line(): ChannelListItem = ChannelListItemEventsSeparator(false).also { item ->
        try {
            ChannelListItemEventsSeparator::class.java.getDeclaredField("key").apply { isAccessible = true }.set(item, "fixes_browse_line")
        } catch (e: Throwable) {
            logger.warn("Couldn't name the line: $e")
        }
    }

    /** [latest] (each channel's last message) without the [hiding] servers' hidden channels, or null if it has none. */
    private fun withoutHidden(latest: Map<Long, Long>, channels: Map<Long, Channel>, hiding: Set<Long>): Map<Long, Long>? {
        val favorites = FavoriteList.byGuild()
        val shownIn = HashMap<Long, Set<Long>>()
        var left: HashMap<Long, Long>? = null
        for (id in latest.keys) {
            val channel = channels[id] ?: continue
            val guildId = channel.i()
            if (guildId !in hiding) continue
            val shown = shownIn.getOrPut(guildId) { followed.followedIn(guildId) + (favorites[guildId] ?: emptySet()) }
            if (id in shown || channel.u() in shown) continue
            val copy = left ?: HashMap(latest)
            copy.remove(id)
            left = copy
        }
        return left
    }

    // endregion

    /** A Show All Channels switch in the server's sheet, under Hide Muted Channels: a copy of that row. */
    private fun showAllSwitch(sheet: WidgetGuildProfileSheet, guildId: Long) {
        val root = sheet.view ?: return
        val originalId = Utils.getResId("guild_profile_sheet_hide_muted_channels", "id")
        var row = root.findViewById<CheckedSetting>(sheetSwitchId)
        if (row == null) {
            val original = root.findViewById<View>(originalId) ?: return
            val list = original.parent as? ViewGroup ?: return
            row = LayoutInflater.from(root.context)
                .inflate(Utils.getResId("widget_guild_profile_actions", "layout"), null)
                .findViewById<CheckedSetting>(originalId) ?: return
            (row.parent as ViewGroup).removeView(row)
            row.id = sheetSwitchId
            list.addView(row, list.indexOfChild(original) + 1)
        }
        val guild = StoreStream.getGuilds().getGuild(guildId)
        row.visibility = if (guild != null && ServerChannels.canBrowse(guild)) View.VISIBLE else View.GONE
        row.setText("Show All Channels")
        row.setOnCheckedListener(null)
        row.isChecked = !followed.hidesOthers(guildId)
        row.setOnCheckedListener { on -> followed.setHidesOthers(guildId, !on) }
    }

    /**
     * Newer Discord's row to follow or unfollow a channel or category in its menu, where a server only lists what you
     * follow. A channel that's shown because you follow its category offers to unfollow that.
     */
    private fun followRow(sheet: WidgetChannelsListItemChannelActions, channel: Channel) {
        val row = ChannelListParts.sheetRow(sheet, followRowId, Utils.getResId("text_action_mark_as_read", "id")) ?: return
        val guildId = channel.i()
        val guild = if (guildId == 0L) null else StoreStream.getGuilds().getGuild(guildId)
        val isCategory = channel.D() == Channel.CATEGORY
        val fits = guild != null && ServerChannels.canBrowse(guild) && followed.hidesOthers(guildId) &&
            (isCategory || ServerChannels.canSee(channel, StoreStream.getPermissions().permissionsByChannel))
        if (!fits) {
            row.visibility = View.GONE
            return
        }
        row.visibility = View.VISIBLE
        val followedIds = followed.followedIn(guildId)
        val byCategory = !isCategory && channel.u() in followedIds
        val id = if (byCategory) channel.u() else channel.k()
        val follows = id in followedIds
        val text = when {
            byCategory -> "Unfollow Channel Category"
            follows -> "Remove from Channel List"
            else -> "Add to Channel List"
        }
        ChannelListParts.label(row, text, if (follows) "ic_close_24dp" else "ic_add_24dp")
        row.setOnClickListener {
            sheet.dismiss()
            // The menu may have been open for a while, and Fixes may have stopped the fix since.
            if (current === this) followed.set(guildId, id, !follows)
        }
    }

    // region joining

    /**
     * Asks a server's questions when it's opened in the first days after joining and its onboarding isn't completed.
     * Members from before aren't asked: the server may have added its onboarding long after they joined.
     */
    private fun askWhenNew(guildId: Long) {
        if (guildId in checkedServers) return
        val joined = StoreStream.getGuilds().getMember(guildId, StoreStream.getUsers().me.id)?.joinedAt?.g() ?: return
        checkedServers.add(guildId)
        if (System.currentTimeMillis() - joined > NEW_FOR_MS) return
        Utils.threadPool.execute {
            try {
                if (OnboardingApi.isCompleted(guildId)) return@execute
                val onboarding = OnboardingApi.load(guildId)
                Utils.mainThread.post { ask(guildId, onboarding) }
            } catch (e: Throwable) {
                logger.error("Couldn't check the onboarding of server $guildId", e)
            }
        }
    }

    /** The onboarding of [guildId] is done, so you can talk in it. */
    fun completed(guildId: Long) {
        gate?.unblock(guildId)
    }

    private fun ask(guildId: Long, onboarding: ServerOnboarding) {
        val asks = onboarding.questions.any { it.whenJoining }
        if (asks) gate?.block(guildId, onboarding)
        val front = OpenActivities.front()
        if (current !== this || front == null || StoreStream.getGuildSelected().selectedGuildId != guildId) {
            // Another server was opened in the meantime: asked the next time.
            checkedServers.remove(guildId)
            return
        }
        if (asks) {
            Utils.openPageWithProxy(front, JoinQuestionsPage(guildId, onboarding))
            return
        }
        JoinQuestionsPage.complete(guildId, onboarding, emptyList(), onboarding.chosen) { error ->
            if (error != null) logger.warn("Couldn't complete the onboarding of server $guildId: $error")
        }
    }

    // endregion

    companion object {
        private const val NEW_FOR_MS = 7L * 24 * 60 * 60 * 1000

        /** The running fix, for its pages and rows. */
        @Volatile var current: OnboardingFix? = null
            private set

        private var rowPatched = false
    }
}
