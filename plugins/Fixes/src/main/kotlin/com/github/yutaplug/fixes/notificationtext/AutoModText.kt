package com.github.yutaplug.fixes.notificationtext

/**
 * What a notification says for a message of AutoMod's (type 24). Such a message has no text and its embed no title, only
 * the message AutoMod caught as the description, and the rest as fields named by Discord's own keys (docs.discord.food,
 * "AutoMod System Messages").
 */
internal object AutoModText {
    const val MESSAGE_TYPE = 24

    /** [caught] is the embed's description, and [field] gets a field's value, or null or an empty text without it. */
    inline fun of(caught: String?, field: (String) -> String?): String {
        val kind = field("notification_type").orEmpty()
        val raid = field("raid_type").orEmpty()
        if (kind.isNotEmpty() || raid.isNotEmpty()) return alert(kind, raid)
        val rule = field("rule_name").orEmpty()
        val did = if (field("decision_outcome") == "blocked") "blocked" else "flagged"
        return caughtText(
            caught?.trim().orEmpty(),
            did,
            rule,
            !field("quarantine_user").isNullOrEmpty() || !field("block_profile_update_type").isNullOrEmpty(),
        )
    }

    fun alert(kind: String, raid: String): String = when {
        kind == "activity_alerts_enabled" -> "AutoMod: activity alerts were turned on"
        kind == "interaction_blocked" -> "AutoMod blocked an app's response"
        kind == "mention_raid" || raid == "MENTION_RAID" -> "AutoMod: possible mention raid"
        else -> "AutoMod: possible raid"
    }

    fun caughtText(caught: String, did: String, rule: String, profile: Boolean): String {
        val what = when {
            profile -> "AutoMod $did a profile"
            caught.isEmpty() -> "AutoMod alert"
            else -> "AutoMod $did a message"
        }
        val named = if (rule.isEmpty()) what else "$what ($rule)"
        return if (caught.isEmpty()) named else "$named: $caught"
    }
}
