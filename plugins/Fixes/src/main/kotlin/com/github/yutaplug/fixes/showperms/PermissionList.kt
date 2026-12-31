package com.github.yutaplug.fixes.showperms

import android.content.Context
import com.github.yutaplug.fixes.newserversettings.roles.StoredWords

/** One of Discord's permissions. */
internal class NamedPermission(
    val bit: Int,
    val part: Part,
    /** Its name in English, as in newer Discord. */
    private val name: String,
    /** The text 126.21 has for it, or null when it doesn't know the permission or has an outdated name for it. */
    private val stored: String? = null,
    /** The channels it does something in ([PermissionList.TEXT] and so on, together), or 0 for only in servers. */
    val places: Int = 0,
    /** The same as [name] and [stored], where a channel has another name for it. */
    private val channelName: String = name,
    private val channelStored: String? = stored,
    /** Newer Discord only shows it in a few servers, so it's left out when nobody gave it. */
    val rare: Boolean = false,
) {
    val value: Long get() = 1L shl bit

    fun nameIn(context: Context, channel: Boolean): String {
        val english = if (channel) channelName else name
        val known = (if (channel) channelStored else stored) ?: return english
        return StoredWords.of(context, known, english)
    }

    enum class Part(private val stored: String, private val title: String) {
        GENERAL("role_permissions_section_general_guild", "General Server Permissions"),
        MEMBERSHIP("role_permissions_section_membership", "Membership Permissions"),
        TEXT("role_permissions_section_text", "Text Channel Permissions"),
        VOICE("role_permissions_section_voice", "Voice Channel Permissions"),
        STAGE("role_permissions_section_stage", "Stage Channel Permissions"),
        EVENTS("role_permissions_section_guild_events", "Events Permissions"),
        ADVANCED("role_permissions_section_advanced", "Advanced Permissions"),
        ;

        /** A channel's page has the first one's name for channels. */
        fun titleIn(context: Context): String =
            if (this == GENERAL) {
                StoredWords.of(context, "role_permissions_section_general_channel", "General Channel Permissions")
            } else {
                StoredWords.of(context, stored, title)
            }
    }
}

/** Every permission there is, also those newer than 126.21, in the order of newer Discord's role page. */
internal object PermissionList {
    const val TEXT = 1
    const val VOICE = 2
    const val STAGE = 4
    private const val ANY = TEXT or VOICE or STAGE

    const val ADMINISTRATOR = 1L shl 3
    const val VIEW_CHANNEL = 1L shl 10

    /** All that's left to someone who's timed out: seeing channels and their old messages. */
    const val TIMED_OUT = VIEW_CHANNEL or (1L shl 16)

    val all: List<NamedPermission> = listOf(
        NamedPermission(
            10,
            NamedPermission.Part.GENERAL,
            "View Channels",
            "role_permissions_view_channel",
            ANY,
            "View Channel",
            "view_channel",
        ),
        NamedPermission(
            4,
            NamedPermission.Part.GENERAL,
            "Manage Channels",
            "manage_channels",
            ANY,
            "Manage Channel",
            "manage_channel",
        ),
        NamedPermission(
            28,
            NamedPermission.Part.GENERAL,
            "Manage Roles",
            "manage_roles",
            ANY,
            "Manage Permissions",
            "manage_permissions",
        ),
        NamedPermission(43, NamedPermission.Part.GENERAL, "Create Expressions"),
        NamedPermission(30, NamedPermission.Part.GENERAL, "Manage Expressions"),
        NamedPermission(7, NamedPermission.Part.GENERAL, "View Audit Log", "view_audit_log"),
        NamedPermission(19, NamedPermission.Part.GENERAL, "View Server Insights", "view_guild_analytics"),
        NamedPermission(41, NamedPermission.Part.GENERAL, "View Server Subscription Insights", rare = true),
        NamedPermission(29, NamedPermission.Part.GENERAL, "Manage Webhooks", "manage_webhooks", ANY),
        NamedPermission(5, NamedPermission.Part.GENERAL, "Manage Server", "manage_server"),
        NamedPermission(0, NamedPermission.Part.MEMBERSHIP, "Create Invite", "create_instant_invite", ANY),
        NamedPermission(26, NamedPermission.Part.MEMBERSHIP, "Change Nickname", "change_nickname"),
        NamedPermission(27, NamedPermission.Part.MEMBERSHIP, "Manage Nicknames", "manage_nicknames"),
        NamedPermission(1, NamedPermission.Part.MEMBERSHIP, "Kick Members", "kick_members"),
        NamedPermission(2, NamedPermission.Part.MEMBERSHIP, "Ban Members", "ban_members"),
        NamedPermission(40, NamedPermission.Part.MEMBERSHIP, "Timeout Members", "moderate_member"),
        NamedPermission(11, NamedPermission.Part.TEXT, "Send Messages", "send_messages", ANY),
        NamedPermission(38, NamedPermission.Part.TEXT, "Send Messages in Threads", "send_messages_in_threads", TEXT),
        NamedPermission(35, NamedPermission.Part.TEXT, "Create Public Threads", "create_public_threads", TEXT),
        NamedPermission(36, NamedPermission.Part.TEXT, "Create Private Threads", "create_private_threads", TEXT),
        NamedPermission(14, NamedPermission.Part.TEXT, "Embed Links", "embed_links", ANY),
        NamedPermission(15, NamedPermission.Part.TEXT, "Attach Files", "attach_files", ANY),
        NamedPermission(6, NamedPermission.Part.TEXT, "Add Reactions", "add_reactions", ANY),
        NamedPermission(18, NamedPermission.Part.TEXT, "Use External Emoji", "role_permissions_use_external_emojis", ANY),
        NamedPermission(
            37,
            NamedPermission.Part.TEXT,
            "Use External Stickers",
            "role_permissions_use_external_stickers",
            ANY,
        ),
        NamedPermission(17, NamedPermission.Part.TEXT, "Mention @everyone, @here, and All Roles", "mention_everyone", ANY),
        NamedPermission(13, NamedPermission.Part.TEXT, "Manage Messages", "manage_messages", ANY),
        NamedPermission(51, NamedPermission.Part.TEXT, "Pin Messages", places = ANY),
        NamedPermission(53, NamedPermission.Part.TEXT, "Manage Official Messages", places = TEXT, rare = true),
        NamedPermission(52, NamedPermission.Part.TEXT, "Bypass Slowmode", places = ANY),
        NamedPermission(34, NamedPermission.Part.TEXT, "Manage Threads", "manage_threads", TEXT),
        NamedPermission(16, NamedPermission.Part.TEXT, "Read Message History", "read_message_history", ANY),
        NamedPermission(12, NamedPermission.Part.TEXT, "Send TTS Messages", "send_tts_messages", ANY),
        NamedPermission(46, NamedPermission.Part.TEXT, "Send Voice Messages", places = ANY),
        NamedPermission(49, NamedPermission.Part.TEXT, "Create Polls", places = ANY),
        NamedPermission(
            31,
            NamedPermission.Part.TEXT,
            "Use Application Commands",
            "role_permissions_use_application_commands",
            ANY,
        ),
        NamedPermission(39, NamedPermission.Part.TEXT, "Use Activities", places = TEXT or VOICE),
        NamedPermission(50, NamedPermission.Part.TEXT, "Use External Apps", places = ANY),
        NamedPermission(20, NamedPermission.Part.VOICE, "Connect", "connect", VOICE or STAGE),
        NamedPermission(21, NamedPermission.Part.VOICE, "Speak", "speak", VOICE),
        NamedPermission(9, NamedPermission.Part.VOICE, "Video", "video", VOICE or STAGE),
        NamedPermission(42, NamedPermission.Part.VOICE, "Use Soundboard", places = VOICE),
        NamedPermission(45, NamedPermission.Part.VOICE, "Use External Sounds", places = VOICE),
        NamedPermission(25, NamedPermission.Part.VOICE, "Use Voice Activity", "use_vad", VOICE),
        NamedPermission(8, NamedPermission.Part.VOICE, "Priority Speaker", "priority_speaker", VOICE),
        NamedPermission(22, NamedPermission.Part.VOICE, "Mute Members", "mute_members", VOICE or STAGE),
        NamedPermission(23, NamedPermission.Part.VOICE, "Deafen Members", "deafen_members", VOICE),
        NamedPermission(24, NamedPermission.Part.VOICE, "Move Members", "move_members", VOICE or STAGE),
        NamedPermission(48, NamedPermission.Part.VOICE, "Set Voice Channel Status", places = VOICE),
        NamedPermission(32, NamedPermission.Part.STAGE, "Request to Speak", "request_to_speak", STAGE),
        NamedPermission(44, NamedPermission.Part.EVENTS, "Create Events", places = VOICE or STAGE),
        NamedPermission(33, NamedPermission.Part.EVENTS, "Manage Events", places = VOICE or STAGE),
        NamedPermission(3, NamedPermission.Part.ADVANCED, "Administrator", "administrator"),
    )

    /** What an owner or admin has. Discord's own `Permission.ALL` lacks everything newer than 126.21. */
    private val everything = all.fold(0L) { bits, one -> if (one.rare) bits else bits or one.value }

    /** The ones that let someone manage the server or its people, which are listed first on a profile. */
    private val strong = intArrayOf(3, 5, 28, 4, 2, 1, 40, 13, 34, 29, 30, 33, 27, 17, 22, 23, 24, 51, 7)

    /** [given] with everything Administrator stands for. */
    fun complete(given: Long): Long = if (given and ADMINISTRATOR == 0L) given else given or everything

    /** Those of [given] for a profile: the strongest first, then the others in Discord's order. */
    fun strongestFirst(given: Long): List<NamedPermission> {
        val found = ArrayList<NamedPermission>()
        for (bit in strong) all.firstOrNull { it.bit == bit &&it.value and given != 0L }?.let { found.add(it) }
        for (one in all) if (one.value and given != 0L && one !in found) found.add(one)
        return found
    }

    /**
     * What a role can do in a channel: what it and [everyone] have in the server, with the channel's changes for
     * everyone and then for the role. For @everyone itself, its changes are both. An admin's can't be changed.
     */
    fun ofRole(everyone: Long, role: Long, forEveryone: Change, forRole: Change): Long {
        val given = everyone or role
        if (given and ADMINISTRATOR != 0L) return complete(given)
        return forRole.on(forEveryone.on(given))
    }

    /** What a channel allows and denies a role or member. */
    class Change(val allowed: Long, val denied: Long) {
        fun on(given: Long): Long = (given and denied.inv()) or allowed

        companion object {
            val NONE = Change(0L, 0L)
        }
    }

    /** Where the channels of [type] are among [NamedPermission.places]. Channels in a category can be of any type. */
    fun placeOf(type: Int): Int = when (type) {
        CATEGORY -> ANY
        VOICE_CHANNEL -> VOICE
        STAGE_CHANNEL -> STAGE
        else -> TEXT
    }

    const val CATEGORY = 4
    private const val VOICE_CHANNEL = 2
    private const val STAGE_CHANNEL = 13
}
