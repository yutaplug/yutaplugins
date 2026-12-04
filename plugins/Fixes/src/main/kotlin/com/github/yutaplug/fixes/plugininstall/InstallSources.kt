package com.github.yutaplug.fixes.plugininstall

import com.discord.models.member.GuildMember
import com.discord.models.message.Message
import com.discord.stores.StoreStream

/**
 * Where plugins may be installed from in one tap, by the same rules as Aliucord's own message menu: anything posted in
 * the Aliucord server's plugin channels, and what its plugin developers and support helpers post in its support
 * channels. "Install plugins from anywhere" ([anywhere]) lifts that limit; plugins from elsewhere are confirmed first.
 */
internal object InstallSources {
    /** Set while the "Install plugins from anywhere" fix is on. */
    @Volatile
    var anywhere = false

    private const val ALIUCORD_SERVER = 811255666990907402L

    /** #plugins-list, #new-plugins and #plugin-development: every message there is trusted. */
    private val pluginChannels = setOf(811275162715553823L, 845784407846813696L, 811261478875299840L)

    /** #support, #plugin-support and #bot-spam: only messages from the roles below. */
    private val supportChannels = setOf(811261298997460992L, 847566769258233926L, 811263527239024640L)

    /** Plugin developer and support helper. */
    private val trustedRoles = setOf(811277662747623464L, 1397067198761144361L)

    /** Whether [message] comes from a place Aliucord trusts plugins from. [member] is its author, when known. */
    fun isTrusted(message: Message, member: GuildMember?): Boolean {
        val channel = message.channelId
        if (pluginChannels.contains(channel)) return true
        if (!supportChannels.contains(channel)) return false
        val author = member?.takeIf { it.guildId == ALIUCORD_SERVER }
            ?: message.author?.let { StoreStream.getGuilds().getMember(ALIUCORD_SERVER, it.id) }
            ?: return false
        return author.roles?.any { trustedRoles.contains(it) } == true
    }

    /** Whether [message]'s plugins get install buttons at all. */
    fun allows(message: Message, member: GuildMember?): Boolean = anywhere || isTrusted(message, member)
}
