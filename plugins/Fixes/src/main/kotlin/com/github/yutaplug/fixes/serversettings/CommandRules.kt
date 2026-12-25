package com.github.yutaplug.fixes.serversettings

/** Whether one role, member or channel can use an app's commands, or one command. */
internal class CommandOverride(val id: Long, val type: Int, val allowed: Boolean) {
    val key: String get() = CommandRules.key(id, type)
}

/**
 * How a server's command permissions work (docs.discord.food, "Application Commands", and Discord's web client). An
 * app's own overrides count for all its commands, except where a command has overrides of its own. The server's id as a
 * role stands for everyone, and the number before it as a channel for all channels.
 *
 * Overrides are kept by [key], as a role and a member could have the same id.
 */
internal object CommandRules {
    const val ROLE = 1
    const val USER = 2
    const val CHANNEL = 3

    /** How many overrides an app or a command can have. */
    const val MOST = 100

    private const val ADMINISTRATOR = 1L shl 3

    fun key(id: Long, type: Int): String = "$id:$type"

    fun allChannels(guildId: Long): Long = guildId - 1

    /** [saved] with the app's two overrides that always exist, which Discord leaves out while they allow. */
    fun ofApp(guildId: Long, saved: Map<String, CommandOverride>): Map<String, CommandOverride> {
        val all = LinkedHashMap(saved)
        for (standard in listOf(CommandOverride(guildId, ROLE, true), CommandOverride(allChannels(guildId), CHANNEL, true))) {
            if (!all.containsKey(standard.key)) all[standard.key] = standard
        }
        return all
    }

    /** What's sent to Discord for an app: everything but the two of [ofApp] while they allow. */
    fun toSaveForApp(guildId: Long, overrides: Collection<CommandOverride>): List<CommandOverride> {
        val everyone = key(guildId, ROLE)
        val everywhere = key(allChannels(guildId), CHANNEL)
        return overrides.filter { !it.allowed || (it.key != everyone && it.key != everywhere) }
    }

    fun same(one: Collection<CommandOverride>, other: Collection<CommandOverride>): Boolean {
        if (one.size != other.size) return false
        val allowed = HashMap<String, Boolean>()
        for (item in one) allowed[item.key] = item.allowed
        return other.all { allowed[it.key] == it.allowed }
    }

    /**
     * Whether a member can use a command going by [app]'s overrides and the [command]'s own (null for the app itself),
     * leaving channels aside. Discord only lets you change the permissions of what you can use yourself.
     *
     * [defaults] is what the app asks for by itself: null for nothing, 0 for administrators only.
     */
    fun canUse(
        guildId: Long,
        userId: Long,
        roles: Collection<Long>,
        permissions: Long,
        app: Map<String, CommandOverride>,
        command: Map<String, CommandOverride>?,
        defaults: Long?,
    ): Boolean {
        // The owner has every permission too.
        if (permissions and ADMINISTRATOR != 0L) return true
        if (command != null) forMember(guildId, userId, roles, command)?.let { return it }
        if (forMember(guildId, userId, roles, app) == false) return false
        if (defaults == null) return true
        return defaults != 0L && permissions and defaults == defaults
    }

    /** The member's own override, else their roles' (one that allows is enough), else everyone's. */
    private fun forMember(guildId: Long, userId: Long, roles: Collection<Long>, overrides: Map<String, CommandOverride>): Boolean? {
        overrides[key(userId, USER)]?.let { return it.allowed }
        var denied = false
        for (role in roles) {
            val override = overrides[key(role, ROLE)] ?: continue
            if (override.allowed) return true
            denied = true
        }
        return if (denied) false else overrides[key(guildId, ROLE)]?.allowed
    }

    /** The names of the permissions in [bits], as newer Discord calls them. */
    fun permissionNames(bits: Long): List<String> {
        if (bits == 0L) return listOf("Administrator")
        val names = ArrayList<String>()
        var bit = 0
        while (bit < NAMES.size) {
            if (bits and (1L shl bit) != 0L) names.add(NAMES[bit])
            bit++
        }
        return names
    }

    /** By their bit's number. */
    private val NAMES = arrayOf(
        "Create Invite", "Kick Members", "Ban Members", "Administrator", "Manage Channels", "Manage Server",
        "Add Reactions", "View Audit Log", "Priority Speaker", "Video", "View Channels", "Send Messages",
        "Send Text-to-Speech Messages", "Manage Messages", "Embed Links", "Attach Files", "Read Message History",
        "Mention Everyone", "Use External Emoji", "View Server Insights", "Connect", "Speak", "Mute Members",
        "Deafen Members", "Move Members", "Use Voice Activity", "Change Nickname", "Manage Nicknames", "Manage Roles",
        "Manage Webhooks", "Manage Expressions", "Use Application Commands", "Request to Speak", "Manage Events",
        "Manage Threads", "Create Public Threads", "Create Private Threads", "Use External Stickers",
        "Send Messages in Threads", "Use Activities", "Timeout Members", "View Monetization Analytics", "Use Soundboard",
        "Create Expressions", "Create Events", "Use External Sounds", "Send Voice Messages", "Use Clyde AI",
        "Set Voice Channel Status", "Create Polls", "Use External Apps", "Pin Messages", "Bypass Slowmode",
        "Manage Official Messages",
    )
}
