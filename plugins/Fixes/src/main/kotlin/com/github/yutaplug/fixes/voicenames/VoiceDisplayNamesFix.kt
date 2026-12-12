package com.github.yutaplug.fixes.voicenames

import android.content.Context
import com.aliucord.patcher.PreHook
import com.aliucord.wrappers.users.globalName
import com.discord.stores.StoreVoiceParticipants
import com.github.yutaplug.fixes.Fix

/**
 * People in calls are named by `StoreVoiceParticipants.VoiceUser.getDisplayName()`, which is the server nickname or
 * else the username: it's from before display names. Aliucord teaches most of 126.21's name helpers display names
 * (`GuildMember.getNickOrUsername`, so the voice users under a channel in the channel list already have them), but
 * not this one, which the voice sheet, the call screen's tiles and title, stage speakers and audience, raised hands
 * and DM calls all use. This puts the display name between the nickname and the username, like newer Discord.
 *
 * The getter only runs for voice views, a few times per participant per update.
 */
internal class VoiceDisplayNamesFix :
    Fix(
        "VoiceDisplayNames",
        "Display names in calls",
        "People in voice channels, calls and stages are shown by their display name when they have no server " +
            "nickname, instead of their username, like everywhere else.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            StoreVoiceParticipants.VoiceUser::class.java.getDeclaredMethod("getDisplayName"),
            PreHook { call ->
                val voiceUser = call.thisObject as StoreVoiceParticipants.VoiceUser
                if (voiceUser.nickname != null) return@PreHook
                val name = voiceUser.user?.globalName ?: return@PreHook
                if (name.trim().isNotEmpty()) call.result = name
            },
        )
    }

    override fun stop(context: Context) {}
}
