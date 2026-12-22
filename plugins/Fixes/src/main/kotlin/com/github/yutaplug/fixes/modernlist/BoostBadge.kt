package com.github.yutaplug.fixes.modernlist

import com.aliucord.Utils
import com.discord.models.guild.Guild

/** 126.21's own badges for boosted servers, which its header has by the server's name. They go with the old icons. */
internal object BoostBadge {
    /** The drawable for [guild]'s level, or 0 for a server without boosts, and with the newer icons. */
    fun of(guild: Guild): Int {
        val level = guild.premiumTier
        val name = when {
            level > 0 -> "ic_guild_badge_premium_tier_${Math.min(level, 3)}"
            guild.premiumSubscriptionCount > 0 -> "ic_guild_nitro_progress"
            else -> return 0
        }
        return if (ModernListFix.hasNewIcons()) 0 else Utils.getResId(name, "drawable")
    }
}
