package com.github.yutaplug.fixes.modernlist

import android.graphics.drawable.Drawable
import com.discord.api.guild.GuildFeature
import com.discord.models.guild.Guild

/** Whether a server is in Server Discovery or just a community one, which newer Discord shows with a label and badge. */
internal enum class ServerKind(val label: String, private val icon: String, private val hasOwnColors: Boolean = false) {
    DISCOVERABLE("Discoverable", "ic_discoverable_badge"),
    COMMUNITY("Community", "ic_community_badge"),

    /** A community server with boosts: newer Discord's house is pink there. Only with the newer icons ([BoostBadge]). */
    BOOSTED_COMMUNITY("Community", "ic_community_badge_boosted", hasOwnColors = true),
    ;

    /** Its badge in [color], or in its own colors when it has them. */
    fun badge(color: Int): Drawable? = ModernListFix.icon(icon, if (hasOwnColors) null else color)

    companion object {
        fun of(guild: Guild): ServerKind? = when {
            GuildFeature.HUB in guild.features -> null
            GuildFeature.DISCOVERABLE in guild.features -> DISCOVERABLE
            GuildFeature.COMMUNITY !in guild.features -> null
            isBoosted(guild) && !hasDiscordsBadge(guild) && ModernListFix.hasNewIcons() -> BOOSTED_COMMUNITY
            else -> COMMUNITY
        }

        private fun isBoosted(guild: Guild) = guild.premiumSubscriptionCount > 0 || guild.premiumTier > 0

        /** Newer Discord has the pink house only where no other badge comes first. */
        private fun hasDiscordsBadge(guild: Guild) =
            GuildFeature.VERIFIED in guild.features || GuildFeature.PARTNERED in guild.features
    }
}
