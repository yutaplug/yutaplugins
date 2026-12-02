package com.github.yutaplug.fixes.copyuserinfo

import com.aliucord.Http
import org.json.JSONObject

/**
 * What can be copied from someone's profile, fresh from Discord (`GET /users/{id}/profile`, with `guild_id` for the
 * server profile): their account's names, bio, avatar and banner, and in a server their nickname, server avatar,
 * server bio and server banner. Anything they haven't set is null.
 */
internal class ProfileInfo(
    val userId: Long,
    val username: String,
    val displayName: String?,
    val bio: String?,
    private val avatar: String?,
    private val banner: String?,
    val guildId: Long,
    val nickname: String?,
    private val guildAvatar: String?,
    val guildBio: String?,
    private val guildBanner: String?,
) {
    val name: String get() = displayName ?: username

    /** Their profile picture, or Discord's default one when they have none. */
    val avatarUrl: String
        get() = if (avatar != null) {
            "$CDN/avatars/$userId/${file(avatar)}"
        } else {
            "$CDN/embed/avatars/${(userId shr 22) % 6}.png"
        }

    val hasAvatar: Boolean get() = avatar != null

    val bannerUrl: String? get() = banner?.let { "$CDN/banners/$userId/${file(it)}" }

    val guildAvatarUrl: String? get() = guildAvatar?.let { "$CDN/guilds/$guildId/users/$userId/avatars/${file(it)}" }

    val guildBannerUrl: String? get() = guildBanner?.let { "$CDN/guilds/$guildId/users/$userId/banners/${file(it)}" }

    /** Whether they have anything of their own in this server's profile. */
    val hasServerProfile: Boolean
        get() = guildId != 0L && (nickname != null || guildAvatar != null || guildBio != null || guildBanner != null)

    companion object {
        private const val CDN = "https://cdn.discordapp.com"

        /** Animated images (their hash starts with a_) as GIFs, others as PNGs, at their largest. */
        private fun file(hash: String): String = "$hash.${if (hash.startsWith("a_")) "gif" else "png"}?size=4096"

        /** Blocking. Throws when Discord can't be reached or says no. */
        fun load(userId: Long, guildId: Long): ProfileInfo {
            var path = "/users/$userId/profile?with_mutual_guilds=false&with_mutual_friends=false"
            if (guildId != 0L) path += "&guild_id=$guildId"
            val json = Http.Request.newDiscordRNRequest(path, "GET").use { request ->
                request.setRequestTimeout(15_000)
                request.execute().use { response ->
                    if (!response.ok()) throw IllegalStateException("Discord answered ${response.statusCode}")
                    JSONObject(response.text())
                }
            }
            val user = json.optJSONObject("user") ?: JSONObject()
            val profile = json.optJSONObject("user_profile")
            val member = json.optJSONObject("guild_member")
            val memberProfile = json.optJSONObject("guild_member_profile")
            return ProfileInfo(
                userId,
                user.optString("username"),
                text(user, "global_name"),
                text(profile, "bio") ?: text(user, "bio"),
                text(user, "avatar"),
                text(profile, "banner") ?: text(user, "banner"),
                if (member != null) guildId else 0L,
                text(member, "nick"),
                text(member, "avatar"),
                text(memberProfile, "bio") ?: text(member, "bio"),
                text(memberProfile, "banner") ?: text(member, "banner"),
            )
        }

        /** A string field, or null when it's missing, null or empty. */
        private fun text(json: JSONObject?, key: String): String? {
            if (json == null || json.isNull(key)) return null
            return json.optString(key).takeIf { it.trim().isNotEmpty() }
        }
    }
}
