package com.github.yutaplug.fixes.onboarding

import com.discord.api.channel.Channel
import com.discord.models.guild.Guild
import com.discord.stores.StoreStream

/** A server's channels, sorted like its channel list, and what it offers to customize them. */
internal object ServerChannels {
    /** A category (null for the channels outside of one) with the channels you can see in it. */
    class Group(val category: Channel?, val channels: List<Channel>)

    private const val VIEW_CHANNEL = 1L shl 10

    private val TYPES = setOf(
        Channel.GUILD_TEXT,
        Channel.GUILD_VOICE,
        Channel.GUILD_ANNOUNCEMENT,
        Channel.GUILD_STAGE_VOICE,
        Channel.GUILD_FORUM,
    )

    fun isVoice(channel: Channel) = channel.D() == Channel.GUILD_VOICE || channel.D() == Channel.GUILD_STAGE_VOICE

    /** Whether [channel] is of a kind that has a row of its own in a server's channel list. */
    fun isListed(channel: Channel) = channel.D() in TYPES

    /** Whether [channel] belongs in a server's channel list and you can see it. */
    fun canSee(channel: Channel, permissions: Map<Long, Long>): Boolean =
        isListed(channel) && ((permissions[channel.k()] ?: 0L) and VIEW_CHANNEL) != 0L

    fun groupsOf(guildId: Long): List<Group> {
        val all = StoreStream.getChannels().getChannelsForGuild(guildId) ?: return emptyList()
        val permissions = StoreStream.getPermissions().permissionsByChannel
        val byCategory = HashMap<Long, MutableList<Channel>>()
        for (channel in all.values) {
            if (!canSee(channel, permissions)) continue
            val category = if (all[channel.u()]?.D() == Channel.CATEGORY) channel.u() else 0L
            byCategory.getOrPut(category) { ArrayList() }.add(channel)
        }
        // Voice channels come after the others, as in the channel list.
        val order = compareBy<Channel>({ isVoice(it) }, { it.w() }, { it.k() })
        val groups = ArrayList<Group>()
        byCategory[0L]?.let { groups.add(Group(null, it.sortedWith(order))) }
        val categories = byCategory.keys.mapNotNull { all[it] }.sortedWith(compareBy({ it.w() }, { it.k() }))
        for (category in categories) groups.add(Group(category, byCategory.getValue(category.k()).sortedWith(order)))
        return groups
    }

    /** By name: Aliucord's patched app has features that 126.21's own enum, which this is built against, doesn't. */
    private fun hasFeature(guild: Guild, name: String): Boolean {
        for (feature in guild.features ?: return false) {
            val known: Enum<*>? = feature
            if (known?.name == name) return true
        }
        return false
    }

    fun hasOnboarding(guild: Guild) = hasFeature(guild, "GUILD_ONBOARDING")

    /** Whether [guild] lets you pick your channels. */
    fun canBrowse(guild: Guild) = hasFeature(guild, "COMMUNITY") || hasOnboarding(guild)

    /** Whether [guild] has questions to answer, so its page is called Channels & Roles. */
    fun hasQuestions(guild: Guild) = hasOnboarding(guild) && hasFeature(guild, "GUILD_ONBOARDING_HAS_PROMPTS")

    fun pageTitle(guild: Guild) = if (hasQuestions(guild)) "Channels & Roles" else "Browse Channels"
}
