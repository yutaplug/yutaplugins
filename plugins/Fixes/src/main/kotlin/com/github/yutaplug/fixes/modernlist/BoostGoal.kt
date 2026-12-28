package com.github.yutaplug.fixes.modernlist

/**
 * How many boosts newer Discord's bar counts to: what level 3 and every perk outside the levels cost together, whatever
 * the server uses now. Discord's web client has these prices in its code, and no request gives the total.
 */
internal object BoostGoal {
    private const val LEVEL_3 = 14
    private const val SERVER_TAG = 3
    private const val ROLE_GRADIENTS = 3

    /** Pets, flex, plants and creepy crawlies. */
    private const val TAG_BADGE_PACKS = 3 + 5 + 3 + 2

    /** Discord leaves these out in servers that can't have them yet, which 126.21 has no reliable way to tell. */
    private const val GAME_SERVERS = 3

    private const val PERKS = SERVER_TAG + ROLE_GRADIENTS + TAG_BADGE_PACKS + GAME_SERVERS

    /** The goal of a server with these [features]. Those that got level 3 from Discord don't need boosts for it. */
    fun of(features: Set<String>): Int = if ("PREMIUM_TIER_3_OVERRIDE" in features) PERKS else LEVEL_3 + PERKS
}
