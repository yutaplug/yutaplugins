package com.github.yutaplug.fixes.servernickname

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.api.guildmember.PatchGuildMemberBody
import com.discord.api.premium.PremiumTier
import com.discord.stores.StoreStream
import com.discord.utilities.rest.RestAPI
import com.github.yutaplug.fixes.Fix

/**
 * Saving a server profile (nickname, server avatar) always sends its bio, an empty one when there's none. Only
 * Nitro members can have a server bio, so Discord turns the whole change down for everyone else. The empty bio
 * is left out of the request for them.
 */
internal class NicknameWithoutNitro :
    Fix(
        "ServerNicknameFix",
        "Server nickname",
        "Fixes not being able to change your server nickname without Nitro.",
    ) {
    private val fields by lazy {
        listOf("nick", "avatar", "banner", "bio").map {
            PatchGuildMemberBody::class.java.getDeclaredField(it).apply { isAccessible = true }
        }
    }

    override fun start(context: Context) {
        patcher.patch(
            RestAPI::class.java.getDeclaredMethod(
                "updateMeGuildMember",
                java.lang.Long.TYPE,
                PatchGuildMemberBody::class.java,
            ),
            PreHook { call ->
                val body = call.args[1] as? PatchGuildMemberBody ?: return@PreHook
                val (nick, avatar, banner, bio) = fields.map { it.get(body) }
                if (bio != "" || hasNitro()) return@PreHook
                @Suppress("UNCHECKED_CAST")
                call.args[1] = PatchGuildMemberBody(
                    nick as String?,
                    avatar as com.discord.nullserializable.NullSerializable<String>?,
                    banner as com.discord.nullserializable.NullSerializable<String>?,
                    null,
                )
            },
        )
    }

    override fun stop(context: Context) {}

    private fun hasNitro(): Boolean = StoreStream.getUsers().me?.premiumTier == PremiumTier.TIER_2
}
