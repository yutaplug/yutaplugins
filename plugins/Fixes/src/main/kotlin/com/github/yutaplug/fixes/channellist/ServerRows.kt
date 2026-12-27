package com.github.yutaplug.fixes.channellist

import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.api.guild.GuildMaxVideoChannelUsers
import com.discord.models.member.GuildMember
import com.discord.stores.StoreStream
import com.discord.stores.StoreThreadsActive
import com.discord.utilities.permissions.PermissionUtils
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemStageAudienceCount
import com.discord.widgets.channels.list.items.ChannelListItemStageVoiceChannel
import com.discord.widgets.channels.list.items.ChannelListItemTextChannel
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.discord.widgets.channels.list.items.ChannelListItemVoiceUser
import com.discord.widgets.guild_role_subscriptions.GuildRoleSubscriptionsFeatureFlag
import com.discord.widgets.stage.model.StageChannel

/**
 * Makes rows for the channels of one server that Discord's list doesn't have, with the same values Discord gives its
 * own (`WidgetChannelListModel.guildListBuilder`): the row picks the channel's icon, lock and marks from them. It reads
 * the stores as they are when it's made, so each build of a list needs a new one.
 */
internal class ServerRows(
    private val guildId: Long,
    private val unreadIds: Set<Long>,
    private val mentions: Map<Long, Int>,
) {
    private val guild = StoreStream.getGuilds().getGuild(guildId)
    private val roles = StoreStream.getGuilds().roles[guildId] ?: emptyMap()
    private val permissions = StoreStream.getPermissions().permissionsByChannel
    private val settings = StoreStream.getUserGuildSettings().guildSettings[guildId]
    private val openId = StoreStream.getChannelsSelected().id
    private val connectedId = StoreStream.getVoiceChannelSelected().selectedVoiceChannelId

    private val withThreads by lazy {
        StoreThreadsActive.`access$getChannelsWithActiveThreadsByGuild`(StoreStream.getThreadsActive(), guildId)
    }

    private val voiceStates by lazy {
        try {
            StoreStream.getVoiceStates().get()[guildId]
        } catch (_: Throwable) {
            null
        } ?: emptyMap()
    }

    /** Who's in each voice or stage channel asked for so far, and each stage's summary. */
    private val people = HashMap<Long, List<ChannelListItemVoiceUser>>()
    private val stages = HashMap<Long, StageChannel?>()

    /** The row of [channel], or null when Discord wouldn't list it because you can't see it. */
    fun of(channel: Channel): ChannelListItem? {
        val canView = PermissionUtils.can(VIEW_CHANNEL, permissions[channel.k()])
        val subscription = isSubscription(channel)
        if (!canView && !subscription) return null
        return when (channel.D()) {
            Channel.GUILD_VOICE -> voice(channel, canView, subscription)
            Channel.GUILD_STAGE_VOICE -> stage(channel, canView, subscription)
            else -> text(channel, canView, subscription)
        }
    }

    /**
     * The rows under a voice or stage channel's own: everyone in a voice channel; the speakers of a stage, then the
     * size of its audience. Empty for other channels.
     */
    fun peopleUnder(channel: Channel): List<ChannelListItem> {
        if (channel.D() == Channel.GUILD_VOICE) return peopleIn(channel)
        if (channel.D() != Channel.GUILD_STAGE_VOICE) return emptyList()
        val stage = stageOf(channel) ?: return emptyList()
        val rows = ArrayList<ChannelListItem>()
        for (person in peopleIn(channel)) if (person.user.id in stage.speakerIds) rows.add(person)
        // Discord counts the audience of a stage that's live also when it's empty.
        if (stage.audienceSize > 0 || stage.stageInstance != null || stage.speakerIds.isNotEmpty()) {
            rows.add(ChannelListItemStageAudienceCount(channel, stage.audienceSize))
        }
        return rows
    }

    /** Whether Discord keeps a voice or stage channel listed while its category is collapsed. */
    fun isBusy(channel: Channel) = channel.k() == connectedId || peopleIn(channel).isNotEmpty()

    /** Text, announcement and forum channels, which share a row. */
    private fun text(channel: Channel, canView: Boolean, subscription: Boolean): ChannelListItem {
        val id = channel.k()
        return ChannelListItemTextChannel(
            channel,
            id == openId,
            mentions[id] ?: 0,
            id in unreadIds,
            settings?.getChannelOverride(id)?.isMuted ?: false,
            channel.v()?.any { it.e() == guildId && it.d() and VIEW_CHANNEL != 0L } ?: false,
            id in withThreads,
            !canView && subscription,
            subscription,
        )
    }

    private fun voice(channel: Channel, canView: Boolean, subscription: Boolean): ChannelListItem {
        val id = channel.k()
        val inside = peopleIn(channel)
        return ChannelListItemVoiceChannel(
            channel,
            id == openId,
            id == connectedId,
            permissions[id],
            mentions[id] ?: 0,
            id in unreadIds,
            inside.size,
            isVoiceLocked(channel, canView, subscription),
            channel.r(),
            inside.any { it.voiceState.j() },
            guild?.maxVideoChannelUsers ?: GuildMaxVideoChannelUsers.Unlimited.INSTANCE,
            isLockedSubscription(channel, subscription),
            subscription,
            StoreStream.getGuildScheduledEvents().getActiveEventForChannel(guildId, id),
        )
    }

    private fun stage(channel: Channel, canView: Boolean, subscription: Boolean): ChannelListItem {
        val id = channel.k()
        val stage = stageOf(channel)
        return ChannelListItemStageVoiceChannel(
            channel,
            id == connectedId,
            permissions[id],
            isVoiceLocked(channel, canView, subscription),
            peopleIn(channel).size,
            stage?.stageInstance,
            stage != null && stage.speakerIds.isNotEmpty(),
            isLockedSubscription(channel, subscription),
            subscription,
        )
    }

    /** Discord's own summary of a stage: its topic while it's live, who's speaking and the size of the audience. */
    private fun stageOf(channel: Channel): StageChannel? = stages.getOrPut(channel.k()) {
        val users = StoreStream.getUsers()
        StoreStream.getStageChannels()
            .getStageChannelsInGuild(guildId, mapOf(channel.k() to channel), users.me.id, users.users, voiceStates)[channel.k()]
    }

    /** Who's in [channel], in Discord's order. Discord's own code makes the rows, given only this channel's people. */
    private fun peopleIn(channel: Channel): List<ChannelListItemVoiceUser> = people.getOrPut(channel.k()) {
        val id = channel.k()
        val inside = voiceStates.filterValues { it.a() == id }
        if (inside.isEmpty()) return@getOrPut emptyList()
        val made = WidgetChannelListModel.VoiceStates.`access$createVoiceStates`(
            WidgetChannelListModel.VoiceStates.INSTANCE,
            inside,
            StoreStream.getUsers().users,
            StoreStream.getGuilds().members[guildId] ?: emptyMap<Long, GuildMember>(),
            mapOf(id to channel),
            StoreStream.getApplicationStreaming().streamsByUser,
            permissions,
            STREAMING_FIRST,
        )
        (made[id] as? List<*>)?.filterIsInstance<ChannelListItemVoiceUser>() ?: emptyList()
    }

    private fun isVoiceLocked(channel: Channel, canView: Boolean, subscription: Boolean) =
        !PermissionUtils.INSTANCE.canEveryoneRole(CONNECT, channel, roles) || (!canView && subscription)

    /** Whether joining a voice or stage channel needs a subscription you don't have. */
    private fun isLockedSubscription(channel: Channel, subscription: Boolean) =
        subscription && !PermissionUtils.can(VIEW_CHANNEL or CONNECT, permissions[channel.k()])

    /** Whether [channel] comes with one of the server's role subscriptions (false at once in servers without any). */
    private fun isSubscription(channel: Channel) =
        ChannelUtils.t(channel, guild, roles[guildId], roles) && subscriptions.canGuildSeePremiumMemberships(guildId)

    private companion object {
        const val VIEW_CHANNEL = 1L shl 10
        const val CONNECT = 1L shl 20

        /** From Kotlin, a class's Companion is the nested class, so the field is read. */
        val subscriptions: GuildRoleSubscriptionsFeatureFlag by lazy {
            val type = GuildRoleSubscriptionsFeatureFlag::class.java
            (type.getField("Companion").get(null) as GuildRoleSubscriptionsFeatureFlag.Companion).instance
        }

        val members: GuildMember.Companion by lazy {
            GuildMember::class.java.getField("Companion").get(null) as GuildMember.Companion
        }

        /** Discord's order of the people in a voice channel: whoever is streaming first, then by name. */
        val STREAMING_FIRST = Comparator<ChannelListItemVoiceUser> { a, b ->
            if (a.isApplicationStreaming != b.isApplicationStreaming) {
                if (a.isApplicationStreaming) -1 else 1
            } else {
                members.compareUserNames(a.user, b.user, a.computed, b.computed)
            }
        }
    }
}
