package com.github.yutaplug.fixes.layout

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.api.channel.Channel
import com.discord.api.thread.ThreadMemberUpdate
import com.discord.models.domain.ModelNotificationSettings
import com.discord.stores.StoreMentions
import com.discord.stores.StoreStream
import com.discord.stores.StoreThreadsJoined
import com.discord.stores.StoreUserGuildSettings
import com.github.yutaplug.fixes.Fix

/**
 * No red mention numbers for what you muted. Discord mutes only the unread mark: mentions are counted all the same.
 * Every number in the app (channels, servers, folders, the tabs, Fixes' own) comes from the counts [StoreMentions]
 * publishes, one per channel, so muted channels are left out of those. Its own record of the mentions stays whole: they
 * count again once the channel is unmuted, and Recent Mentions still lists them.
 *
 * Everything here runs on Discord's store thread, a few times per message read or mention received, not per row.
 */
internal class HideMutedMentionsFix :
    Fix(
        "HideMutedMentions",
        "Hide mention badges of muted servers and channels",
        "Servers, categories, channels and threads you muted no longer show the red number for unread mentions. " +
            "The mentions are still in Recent Mentions. Direct messages keep their numbers.",
    ) {
    private val counts by lazy {
        StoreMentions::class.java.getDeclaredField("countsSnapshot").apply { isAccessible = true }
    }

    /** Off before the hooks are gone, so that the last count after turning it off is Discord's own. */
    @Volatile private var hiding = false

    override fun start(context: Context) {
        patcher.patch(
            StoreMentions::class.java.getDeclaredMethod("snapshotData"),
            Hook { call -> if (hiding) leaveOutMuted(call.thisObject as StoreMentions) },
        )
        // Discord doesn't count again when only a mute changes. These settings are published after the counts are, so
        // it has to be in a turn of its own.
        patcher.patch(
            StoreUserGuildSettings::class.java.getDeclaredMethod("snapshotData"),
            Hook { if (hiding) countAgain() },
        )
        // A thread's mute is kept with the threads you joined. Only your own changes to one come through here.
        patcher.patch(
            StoreThreadsJoined::class.java.getDeclaredMethod("handleThreadMemberUpdate", ThreadMemberUpdate::class.java),
            Hook { if (hiding) countAgain() },
        )
        hiding = true
        countAgain()
    }

    override fun stop(context: Context) {
        hiding = false
        countAgain()
    }

    private fun countAgain() {
        StoreStream.getDispatcherYesThisIsIntentional().schedule { StoreStream.getMentions().markChanged() }
    }

    private fun leaveOutMuted(store: StoreMentions) {
        val all = store.mentionCounts
        if (all.isEmpty()) return
        // The live settings: the published ones can still be the old ones here.
        val settings = StoreStream.getUserGuildSettings().`getGuildSettingsInternal$app_productionGoogleRelease`()
        val shown = HashMap<Long, Int>()
        for ((id, count) in all) if (!isMuted(id, settings)) shown[id] = count
        // A new map, since Discord saves the one it made.
        if (shown.size != all.size) counts.set(store, shown)
    }

    /** Muted itself, or through what it's in: a thread's channel, a channel's category, or the server. */
    private fun isMuted(id: Long, settings: Map<Long, ModelNotificationSettings>): Boolean {
        val channels = StoreStream.getChannels()
        val channel = channels.getChannel(id) ?: return false
        val guildId = channel.i()
        if (guildId == 0L) return false
        if (joinedThreads.`getAllJoinedThreadsInternal$app_productionGoogleRelease`()[id]?.muted == true) return true
        val mutes = settings[guildId] ?: return false
        if (mutes.isMuted) return true
        var place: Channel? = channel
        var levels = 0
        while (place != null && levels++ < 3) {
            if (mutes.getChannelOverride(place.k())?.isMuted == true) return true
            place = if (place.u() == 0L) null else channels.getChannel(place.u())
        }
        return false
    }

    /** Only StoreStream's Companion has it, and from Kotlin that name means the nested class: read the field. */
    private val joinedThreads by lazy {
        (StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion).threadsJoined
    }
}
