package com.github.yutaplug.fixes.notifications

import android.annotation.SuppressLint
import android.content.Context
import android.os.PowerManager
import android.view.View
import androidx.core.app.NotificationCompat
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.utils.SerializedName
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreStream
import com.discord.utilities.fcm.NotificationClient
import com.discord.utilities.fcm.NotificationRenderer
import com.discord.utilities.persister.Persister
import com.discord.widgets.settings.WidgetSettings
import com.github.yutaplug.fixes.Fix

/**
 * Newer Discord's Notifications settings: the Notifications row of User Settings opens [NotificationSettingsPage]
 * instead of 126.21's page. It has this device's switches (with "Wake screen for notifications", which 126.21 keeps
 * but never shows or does), the account's options ([AccountSwitch]) and the badge options.
 *
 * The badge options are the `flags` of the account's notification settings, which 126.21 doesn't know. Discord has no
 * way to ask for them (the endpoint only takes a PATCH, and refuses an empty one with "Invalid Form Body"), so they're
 * read from READY's `notification_settings` and `NOTIFICATION_SETTINGS_UPDATE` through Aliucord's gateway events, and
 * saved, so they're known at once after a restart or when the fix is turned on between connections.
 */
internal class NotificationSettings :
    Fix(
        "Notifications",
        "Notification settings",
        "The Notifications settings page has newer Discord's options: reactions, friends, events, badges and waking " +
            "the screen.",
    ) {
    /** The badge `flags`, once known (saved, so they outlast a restart). */
    var badgeFlags: Int?
        get() = settings.getInt(BADGE_FLAGS_KEY, -1).takeIf { it >= 0 }
        set(value) = settings.setInt(BADGE_FLAGS_KEY, value ?: -1)

    /** Told on the main thread when the flags change, for the open page. */
    @Volatile var onBadgeFlags: (() -> Unit)? = null

    @Volatile private var listening = false

    class FlagsJson(@SerializedName("flags") val flags: Int? = null)

    class ReadyFlags(@SerializedName("notification_settings") val notificationSettings: FlagsJson? = null)

    private fun takeFlags(json: FlagsJson?) {
        val flags = json?.flags ?: return
        if (!listening || flags == badgeFlags) return
        badgeFlags = flags
        Utils.mainThread.post { onBadgeFlags?.invoke() }
    }

    override fun start(context: Context) {
        current = this
        listening = true
        GatewayAPI.onEvent("READY", ReadyFlags::class.java) { takeFlags(it.notificationSettings) }
        GatewayAPI.onEvent("NOTIFICATION_SETTINGS_UPDATE", FlagsJson::class.java) { takeFlags(it) }
        // The Notifications row's tap. A listener the view calls, so ART can't have inlined it anywhere.
        val rowTap = Class.forName(WidgetSettings::class.java.name + "\$onViewBound\$\$inlined\$with\$lambda\$5")
        patcher.patch(
            rowTap.getDeclaredMethod("onClick", View::class.java),
            PreHook { call ->
                val row = call.args[0] as? View ?: return@PreHook
                Utils.openPageWithProxy(row.context, NotificationSettingsPage())
                call.result = null
            },
        )
        patcher.patch(
            NotificationRenderer::class.java.getDeclaredMethod(
                "access\$displayNotification",
                NotificationRenderer::class.java,
                Context::class.java,
                Integer.TYPE,
                NotificationCompat.Builder::class.java,
            ),
            Hook { call -> if (device().isWake) wake(call.args[1] as Context) },
        )
    }

    override fun stop(context: Context) {
        listening = false
        onBadgeFlags = null
        try {
            val ours = setOf(ReadyFlags::class.java, FlagsJson::class.java)
            val registered = GatewayAPI::class.java.getMethod("getRegisteredEventListeners").invoke(GatewayAPI) as MutableList<*>
            val typeOf = Class.forName("com.aliucord.api.GatewayAPI\$RegisteredEventListener").getMethod("getType")
            registered.removeAll { it != null && typeOf.invoke(it) in ours }
        } catch (_: Throwable) {
        }
        if (current === this) current = null
    }

    companion object {
        private const val BADGE_FLAGS_KEY = "notificationsBadgeFlags"

        /** The running fix, for the page (which Android can recreate by itself). */
        @Volatile var current: NotificationSettings? = null
            private set

        @Suppress("UNCHECKED_CAST")
        private fun stored(): Persister<NotificationClient.SettingsV2> {
            val store = StoreStream.getNotifications()
            val field = store.javaClass.getDeclaredField("notificationSettings")
            field.isAccessible = true
            return field.get(store) as Persister<NotificationClient.SettingsV2>
        }

        /** This device's notification settings. */
        fun device(): NotificationClient.SettingsV2 = stored().get()

        /** 126.21 has this setting but nothing to change it with. */
        fun setWake(on: Boolean) {
            stored().getAndSet(true) { s ->
                s.copy(s.isEnabled, s.isEnabledInApp, on, s.isDisableBlink, s.isDisableSound, s.isDisableVibrate, s.token, s.locale, s.sendBlockedChannels)
            }
        }

        @SuppressLint("WakelockTimeout")
        @Suppress("DEPRECATION")
        private fun wake(context: Context) {
            val screen = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (screen.isInteractive) return
            // Some phones don't allow it; the notification must show anyway.
            try {
                val lock = screen.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "Fixes:notification")
                lock.setReferenceCounted(false)
                lock.acquire(1_000L)
            } catch (_: Throwable) {
            }
        }
    }
}
