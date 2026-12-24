package com.github.yutaplug.fixes.quietnotifications

import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompatBuilder
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.utilities.fcm.NotificationClient
import com.github.yutaplug.fixes.Fix

/**
 * Makes "Disable notifications light", "Disable notifications vibration" and "Disable sounds" work on Android 8 and
 * newer. Discord sets those on each notification, but Android takes them from the notification's channel since then,
 * and Discord's channels have all three on. An app can't change a channel it has made, so while one of the switches is
 * on, notifications go to a copy of their channel without what's turned off ([QuietChannels]).
 *
 * Aliucord loads plugins when Discord's screen opens. A push that starts Discord by itself, after Android closed it,
 * is shown without any plugin, so on Discord's own channel.
 */
internal class QuietNotificationsFix :
    Fix(
        "QuietNotifications",
        "Notification light, vibration and sounds",
        "The switches for these in Discord's Notifications settings work on Android 8 and newer. After Android closes " +
            "Discord in the background, they work again once you open it.",
    ) {
    override fun start(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val channels = QuietChannels(context.applicationContext)
        // Every notification of Discord's is made here, and it's too long for ART to inline, unlike Builder.build().
        patcher.patch(
            NotificationCompatBuilder::class.java.getDeclaredConstructor(NotificationCompat.Builder::class.java),
            PreHook { call ->
                val builder = call.args[0] as NotificationCompat.Builder
                if (builder.mChannelId !in ALERTS) return@PreHook
                // The notification must show anyway.
                try {
                    channels.pick(builder.mChannelId, builder.mShortcutId)?.let { builder.mChannelId = it }
                } catch (e: Throwable) {
                    logger.error("Couldn't quiet a notification", e)
                }
            },
        )
        cleanUp { channels.removeUnused(keepCurrent = true) }
    }

    override fun stop(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val channels = QuietChannels(context.applicationContext)
        cleanUp { channels.removeUnused(keepCurrent = false) }
    }

    private fun cleanUp(work: () -> Unit) {
        Utils.threadPool.execute {
            try {
                work()
            } catch (e: Throwable) {
                logger.error("Couldn't remove old notification channels", e)
            }
        }
    }

    private companion object {
        /** Discord's channels, without the silent ones of a running call and of game detection. */
        val ALERTS = setOf(
            NotificationClient.NOTIF_CHANNEL_CALLS,
            NotificationClient.NOTIF_CHANNEL_MESSAGES,
            NotificationClient.NOTIF_CHANNEL_MESSAGES_DIRECT,
            NotificationClient.NOTIF_CHANNEL_FORUM_POST_CREATE,
            NotificationClient.NOTIF_CHANNEL_SOCIAL,
            NotificationClient.NOTIF_CHANNEL_STAGE_START,
            NotificationClient.NOTIF_GUILD_SCHEDULED_EVENT_START,
            NotificationClient.NOTIF_GENERAL,
            NotificationClient.NOTIF_GENERAL_HIGH_PRIO,
        )
    }
}
