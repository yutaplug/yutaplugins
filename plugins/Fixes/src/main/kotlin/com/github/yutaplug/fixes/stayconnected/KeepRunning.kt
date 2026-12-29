package com.github.yutaplug.fixes.stayconnected

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import androidx.work.impl.foreground.SystemForegroundDispatcher
import androidx.work.impl.foreground.SystemForegroundService
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.github.yutaplug.fixes.FixPatcher
import java.lang.ref.WeakReference

/**
 * The notification that makes Android keep the app running. A plugin can't declare a service, so this borrows the one
 * WorkManager has in Discord's manifest, which none of Discord's own work uses: given its own "notify" intent, it shows
 * the notification in the foreground by itself. Main thread.
 */
internal class KeepRunning(private val logger: Logger, private val onDisconnect: () -> Unit) {
    private var wanted = false
    private var service: WeakReference<SystemForegroundService>? = null

    fun patch(patcher: FixPatcher) {
        patcher.patch(
            SystemForegroundService::class.java.getDeclaredMethod(
                "onStartCommand",
                Intent::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            ),
            Hook { call ->
                val intent = call.args[0] as? Intent ?: return@Hook
                if (intent.action == ACTION_DISCONNECT) {
                    call.result = Service.START_NOT_STICKY
                    Utils.mainThread.post(onDisconnect)
                } else if (intent.getStringExtra("KEY_WORKSPEC_ID") == WORK_ID) {
                    // Android would start it again after closing the app, and then there are no plugins to end it.
                    call.result = Service.START_NOT_STICKY
                    val started = WeakReference(call.thisObject as SystemForegroundService)
                    // It goes to the foreground in a message queued before this one. Android closes an app that ends
                    // a service before that.
                    Utils.mainThread.post {
                        service = started
                        if (!wanted) end()
                    }
                }
            },
        )
    }

    /** Whether Android let it start. [minutes] is what the notification says, null for no limit. */
    fun start(minutes: Int?): Boolean {
        val context = Utils.appContext
        // From this on Android wants a type for the service, which Discord's manifest doesn't give it.
        if (context.applicationInfo.targetSdkVersion >= 34) {
            logger.warn("Not staying connected: this app is made for Android 14 or newer")
            return false
        }
        return try {
            val info = ForegroundInfo(NOTIFICATION_ID, notification(context, minutes))
            ContextCompat.startForegroundService(context, SystemForegroundDispatcher.createNotifyIntent(context, WORK_ID, info))
            wanted = true
            true
        } catch (e: Throwable) {
            logger.error("Android didn't let Discord stay connected", e)
            false
        }
    }

    fun stop() {
        wanted = false
        end()
    }

    /** Does nothing while the service is still starting: the hook ends it then. */
    private fun end() {
        val running = service?.get()
        service = null
        try {
            running?.stop()
        } catch (e: Throwable) {
            logger.error("Couldn't take the notification away", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun notification(context: Context, minutes: Int?): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            makeChannel(context)
            Notification.Builder(context, CHANNEL_ID)
        } else {
            Notification.Builder(context).setPriority(Notification.PRIORITY_LOW)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        val disconnect = Intent(context, SystemForegroundService::class.java).setAction(ACTION_DISCONNECT)
        val icon = Utils.getResId("ic_notification_24dp", "drawable")
        builder
            .setSmallIcon(if (icon != 0) icon else android.R.drawable.stat_notify_chat)
            .setContentTitle("Staying connected")
            .setContentText(
                when {
                    minutes == null -> "Until you disconnect"
                    minutes < 60 -> "For $minutes minutes after you left"
                    else -> "For ${minutes / 60} hours after you left"
                },
            )
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(0, "Disconnect", PendingIntent.getService(context, 0, disconnect, flags)).build())
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            builder.setContentIntent(PendingIntent.getActivity(context, NOTIFICATION_ID, it, flags))
        }
        return builder.build()
    }

    companion object {
        private const val ACTION_DISCONNECT = "com.github.yutaplug.fixes.DISCONNECT"
        private const val WORK_ID = "fixes-stay-connected"
        private const val CHANNEL_ID = "fixes_stay_connected"
        private const val NOTIFICATION_ID = 0x57A9C0

        /** Leaves it as the user set it in Android's settings when it's there already. */
        @RequiresApi(26)
        private fun makeChannel(context: Context) {
            val channel = NotificationChannel(CHANNEL_ID, "Connected in the background", NotificationManager.IMPORTANCE_LOW)
            channel.description = "Shown while Discord stays connected after you leave it"
            channel.setShowBadge(false)
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }

        /**
         * Android's settings for this notification. Only the user can hide it, there: a service has to have one, and
         * Android shows it even when the app itself makes its channel a silent or blocked one.
         */
        @RequiresApi(26)
        fun openSettings(context: Context) {
            // There's nothing to open before the first time it was shown.
            makeChannel(context)
            context.startActivity(
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
