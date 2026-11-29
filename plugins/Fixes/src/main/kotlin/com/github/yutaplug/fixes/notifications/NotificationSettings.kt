package com.github.yutaplug.fixes.notifications

import android.annotation.SuppressLint
import android.content.Context
import android.os.PowerManager
import android.view.View
import androidx.core.app.NotificationCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.domain.Model
import com.discord.models.domain.ModelPayload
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
 * The badge options are the `flags` of the account's notification settings, which READY sends (`notification_settings`)
 * and 126.21 skips; this reads them there.
 */
internal class NotificationSettings :
    Fix(
        "Notifications",
        "Notification settings",
        "The Notifications settings page has newer Discord's options: reactions, friends, events, badges and waking " +
            "the screen.",
    ) {
    /** The badge `flags`, once known. */
    @Volatile var badgeFlags: Int? = null

    /** The READY reader whose next field name is a top-level one, and the one about to skip notification settings. */
    private val atTopLevel = ThreadLocal<Model.JsonReader?>()
    private val aboutToSkip = ThreadLocal<Model.JsonReader?>()

    override fun start(context: Context) {
        current = this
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
        readBadgeFlags()
    }

    override fun stop(context: Context) {
        if (current === this) current = null
        atTopLevel.remove()
        aboutToSkip.remove()
    }

    private fun readBadgeFlags() {
        // Each of READY's top-level fields is read by one assignField call; its first name is the field's.
        val assign = ModelPayload::class.java.getDeclaredMethod("assignField", Model.JsonReader::class.java)
        patcher.patch(assign, PreHook { call -> atTopLevel.set(call.args[0] as Model.JsonReader) })
        patcher.patch(
            assign,
            Hook {
                atTopLevel.remove()
                aboutToSkip.remove()
            },
        )
        patcher.patch(
            Model.JsonReader::class.java.getDeclaredMethod("nextName"),
            Hook { call ->
                val reader = call.thisObject as Model.JsonReader
                if (atTopLevel.get() !== reader) return@Hook
                atTopLevel.remove()
                if (call.result == "notification_settings") aboutToSkip.set(reader)
            },
        )
        // 126.21 skips the field: it's read here instead.
        patcher.patch(
            Model.JsonReader::class.java.getDeclaredMethod("skipValue"),
            PreHook { call ->
                val reader = call.thisObject as Model.JsonReader
                if (aboutToSkip.get() !== reader) return@PreHook
                aboutToSkip.remove()
                var flags: Int? = null
                reader.nextObject { name -> if (name == "flags") flags = reader.nextInt(0) else reader.skipValue() }
                if (flags != null) badgeFlags = flags
                call.result = null
            },
        )
    }

    companion object {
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
