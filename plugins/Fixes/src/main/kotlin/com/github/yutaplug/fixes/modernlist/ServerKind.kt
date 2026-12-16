package com.github.yutaplug.fixes.modernlist

import com.discord.api.guild.GuildFeature
import com.discord.models.guild.Guild

/** Whether a server is in Server Discovery or just a community one, which newer Discord shows with a label and badge. */
internal enum class ServerKind(val label: String, val icon: String) {
    DISCOVERABLE("Discoverable", "ic_discoverable_badge"),
    COMMUNITY("Community", "ic_community_badge"),
    ;

    companion object {
        fun of(guild: Guild): ServerKind? = when {
            GuildFeature.HUB in guild.features -> null
            GuildFeature.DISCOVERABLE in guild.features -> DISCOVERABLE
            GuildFeature.COMMUNITY in guild.features -> COMMUNITY
            else -> null
        }
    }
}
