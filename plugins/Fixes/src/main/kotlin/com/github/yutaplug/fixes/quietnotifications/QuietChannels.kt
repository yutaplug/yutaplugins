package com.github.yutaplug.fixes.quietnotifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import androidx.annotation.RequiresApi
import com.github.yutaplug.fixes.notifications.NotificationSettings

/**
 * Copies of Discord's notification channels without a light, vibration or sound. A copy has everything else as the
 * user set it for the original in Android's settings. As a channel can't be changed later, its id says what it was
 * made from: when the original's settings change, the next notification gets a new copy.
 */
@RequiresApi(26)
internal class QuietChannels(private val context: Context) {
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    /** The channel for a notification of [channelId], or null to leave it on that one. */
    fun pick(channelId: String, conversation: String?): String? {
        var off = turnedOff()
        if (off == 0) return null
        val original = manager.getNotificationChannel(channelId) ?: return null
        if (original.importance == NotificationManager.IMPORTANCE_NONE) return null
        // A chat with settings of its own in Android's settings keeps those.
        if (Build.VERSION.SDK_INT >= 30 && conversation != null &&
            manager.getNotificationChannel(channelId, conversation)?.conversationId != null
        ) {
            return null
        }
        // While the phone is on vibrate, Android vibrates for a channel that has a sound but no vibration.
        if (off and VIBRATION != 0 && onVibrate()) off = off or SOUND

        val id = idOf(original, off)
        if (manager.getNotificationChannel(id) == null) manager.createNotificationChannel(copy(original, id, off))
        return id
    }

    /**
     * Removes the copies no longer needed, or all of them. Removing a channel removes its notifications too, so one
     * that has any stays until the next time.
     */
    fun removeUnused(keepCurrent: Boolean) {
        val all = manager.notificationChannels
        val copies = all.filter { it.id.startsWith(PREFIX) }
        if (copies.isEmpty()) return
        val keep = HashSet<String>()
        for (shown in manager.activeNotifications) shown.notification.channelId?.let { keep.add(it) }
        val off = turnedOff()
        if (keepCurrent && off != 0) {
            for (original in all) {
                if (original.id.startsWith(PREFIX)) continue
                keep.add(idOf(original, off))
                if (off and VIBRATION != 0) keep.add(idOf(original, off or SOUND))
            }
        }
        for (copy in copies) if (copy.id !in keep) manager.deleteNotificationChannel(copy.id)
    }

    private fun turnedOff(): Int {
        val switches = NotificationSettings.device()
        return (if (switches.isDisableBlink) LIGHT else 0) or
            (if (switches.isDisableVibrate) VIBRATION else 0) or
            (if (switches.isDisableSound) SOUND else 0)
    }

    private fun onVibrate(): Boolean =
        (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).ringerMode == AudioManager.RINGER_MODE_VIBRATE

    private fun idOf(original: NotificationChannel, off: Int): String {
        val made = listOf(
            original.importance,
            original.sound?.toString(),
            original.shouldVibrate(),
            original.vibrationPattern?.contentToString(),
            original.shouldShowLights(),
            original.canShowBadge(),
            original.lockscreenVisibility,
        ).toString().hashCode()
        return PREFIX + original.id + ":" + off + ":" + Integer.toHexString(made)
    }

    private fun copy(original: NotificationChannel, id: String, off: Int): NotificationChannel {
        val without = ArrayList<String>()
        if (off and LIGHT != 0) without.add("light")
        if (off and VIBRATION != 0) without.add("vibration")
        if (off and SOUND != 0) without.add("sound")
        val name = "${original.name} (no ${without.joinToString(", ")})"
        return NotificationChannel(id, name, original.importance).apply {
            description = original.description
            group = original.group
            setShowBadge(original.canShowBadge())
            lockscreenVisibility = original.lockscreenVisibility
            lightColor = original.lightColor
            enableLights(off and LIGHT == 0 && original.shouldShowLights())
            // Setting a pattern turns vibration on, so this order.
            if (off and VIBRATION == 0) vibrationPattern = original.vibrationPattern
            enableVibration(off and VIBRATION == 0 && original.shouldVibrate())
            if (off and SOUND == 0) setSound(original.sound, original.audioAttributes) else setSound(null, null)
        }
    }

    private companion object {
        const val PREFIX = "fixes-quiet:"
        const val LIGHT = 1
        const val VIBRATION = 2
        const val SOUND = 4
    }
}
