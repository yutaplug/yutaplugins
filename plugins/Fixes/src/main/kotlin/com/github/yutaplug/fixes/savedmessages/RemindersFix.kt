package com.github.yutaplug.fixes.savedmessages

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.Hook
import com.discord.models.user.CoreUser
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.discord.widgets.user.WidgetUserMentions
import com.github.yutaplug.fixes.Fix
import java.util.Collections
import java.util.WeakHashMap

/**
 * Message reminders as newer Discord has them, saved to your account (a saved message with a due date):
 * - "Create Reminder" / "Edit Reminder" in the message long-press menu, opening the Remind Me sheet;
 * - a clock button in Recent Mentions' top bar listing your reminders;
 * - a notification when one is due, while Discord runs (missed ones are shown when it starts again).
 */
internal class RemindersFix :
    Fix(
        "MessageReminders",
        "Message reminders",
        "Get reminded about a message later, from its long-press menu, with a notification when it's due. " +
            "Your reminders are listed from Recent Mentions' top bar and saved to your account, like on newer Discord.",
    ) {
    private val main = Handler(Looper.getMainLooper())
    private val rowId = View.generateViewId()
    private val menuItemId = View.generateViewId()
    private val rows = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val toolbars = Collections.newSetFromMap(WeakHashMap<Toolbar, Boolean>())
    private val pages = Collections.newSetFromMap(WeakHashMap<RemindersPage, Boolean>())
    private var receiver: BroadcastReceiver? = null
    private val tick = Runnable { onChanged() }
    private val onChange: () -> Unit = { onChanged() }

    /** Notifications posted this session, so completed or moved reminders' ones can be taken back. */
    private val posted = HashSet<Int>()

    @Volatile internal var running = false
        private set

    override fun importLegacySettings(legacy: SettingsAPI) {
        if (legacy.exists(LEGACY_NOTIFIED) && !settings.exists(KEY_NOTIFIED)) {
            settings.setString(KEY_NOTIFIED, legacy.getString(LEGACY_NOTIFIED, ""))
        }
    }

    override fun start(context: Context) {
        running = true
        SavedUi.pluginResources = resources
        SavedMessages.use(this)
        SavedMessages.addListener(onChange)
        patchMessageMenu()
        patchMentionsToolbar()
        registerAlarm()
        onChanged()
    }

    override fun stop(context: Context) {
        running = false
        SavedMessages.removeListener(onChange)
        SavedMessages.release(this)
        main.removeCallbacks(tick)
        runCatching { alarms().cancel(alarmIntent()) }
        receiver?.let { runCatching { Utils.appContext.unregisterReceiver(it) } }
        receiver = null
        posted.forEach { id -> runCatching { notifications().cancel(NOTIFICATION_TAG, id) } }
        posted.clear()
        ArrayList(rows).forEach { (it.parent as? ViewGroup)?.removeView(it) }
        rows.clear()
        toolbars.forEach { runCatching { it.menu?.removeItem(menuItemId) } }
        toolbars.clear()
        pages.clear()
    }

    private fun onChanged() {
        if (!running) return
        checkDue()
        scheduleNext()
        ArrayList(pages).forEach { it.render() }
    }

    internal fun register(page: RemindersPage) {
        pages.add(page)
    }

    // region message menu

    private fun patchMessageMenu() {
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                val actions = call.thisObject as WidgetChatListActions
                val model = call.args[0] as WidgetChatListActions.Model
                val channel = model.channel ?: return@Hook
                val message = model.message
                val container = actions.view?.findViewById<LinearLayout>(Utils.getResId("dialog_chat_actions_container", "id"))
                    ?: return@Hook
                val row = SavedUi.addMenuRow(container, rowId, Utils.getResId("dialog_chat_actions_pin", "id")) ?: return@Hook
                rows.add(row)
                val context = row.context
                val icon = SavedUi.discordDrawable(context, "ic_clock_24dp")
                row.compoundDrawableTintList?.let { icon?.mutate()?.setTintList(it) }
                row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, SavedUi.discordDrawable(context, "exo_ic_chevron_right"), null)
                val channelId = channel.k()
                val messageId = message.id
                row.visibility = if (message.isLocal || messageId <= 0L) View.GONE else View.VISIBLE
                label(row, channelId, messageId)
                // Reminders set on other devices since the list was loaded.
                SavedMessages.refreshInBackground(REFRESH_MAX_AGE_MS) { if (row.isAttachedToWindow) label(row, channelId, messageId) }
                row.setOnClickListener {
                    if (!running) return@setOnClickListener
                    // The menu's own screen: Aliucord's appActivity can be a screen that was already closed.
                    val manager = actions.activity?.supportFragmentManager ?: return@setOnClickListener
                    val author = message.author?.let { CoreUser(it).username }
                    val preview = message.content?.replace('\n', ' ')?.trim()?.takeIf { it.isNotEmpty() }
                    actions.dismiss()
                    RemindMeSheet.show(this, SavedMessage(channelId, messageId, channel.i(), 0L, 0L, author, preview, null), false, manager)
                }
            },
        )
    }

    private fun label(row: TextView, channelId: Long, messageId: Long) {
        row.text = if (SavedMessages.get(channelId, messageId)?.isReminder == true) "Edit Reminder" else "Create Reminder"
    }

    // endregion

    // region Recent Mentions

    /** A clock button in Recent Mentions' top bar, opening your reminders. Discord rebuilds that menu often. */
    private fun patchMentionsToolbar() {
        patcher.patch(
            WidgetUserMentions::class.java.getDeclaredMethod("configureToolbar", String::class.java),
            Hook { call ->
                val fragment = call.thisObject as WidgetUserMentions
                val toolbar = fragment.appActivity?.u ?: return@Hook
                val menu = toolbar.menu ?: return@Hook
                if (menu.findItem(menuItemId) != null) return@Hook
                val context = toolbar.context
                menu.add(Menu.NONE, menuItemId, Menu.NONE, "Reminders").apply {
                    icon = SavedUi.toolbarTint(context, SavedUi.discordDrawable(context, "ic_clock_24dp"))
                    setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                    // The item's own listener runs before the toolbar's, which only knows Discord's items.
                    setOnMenuItemClickListener {
                        if (running && fragment.isAdded) Utils.openPageWithProxy(fragment.requireContext(), RemindersPage(this@RemindersFix))
                        true
                    }
                }
                toolbars.add(toolbar)
            },
        )
    }

    // endregion

    // region due reminders

    private fun notifications() = Utils.appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun alarms() = Utils.appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun alarmIntent(): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        val intent = Intent(ACTION_DUE).setPackage(Utils.appContext.packageName)
        return PendingIntent.getBroadcast(Utils.appContext, 0, intent, flags)
    }

    /** The alarm wakes Discord's process in Doze while it's alive; reminders missed while it wasn't are shown on start. */
    private fun registerAlarm() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                main.post { onChanged() }
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                Utils.appContext.registerReceiver(receiver, IntentFilter(ACTION_DUE), Context.RECEIVER_NOT_EXPORTED)
            } else {
                Utils.appContext.registerReceiver(receiver, IntentFilter(ACTION_DUE))
            }
            this.receiver = receiver
        } catch (e: Throwable) {
            logger.error("Couldn't register the reminder alarm", e)
        }
    }

    private fun scheduleNext() {
        main.removeCallbacks(tick)
        val alarms = alarms()
        alarms.cancel(alarmIntent())
        val now = System.currentTimeMillis()
        val next = SavedMessages.reminders().firstOrNull { it.dueAt > now }?.dueAt ?: return
        main.postDelayed(tick, next - now + 250)
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarmIntent())
            } else {
                alarms.set(AlarmManager.RTC_WAKEUP, next, alarmIntent())
            }
        } catch (e: Throwable) {
            logger.error("Couldn't schedule the reminder alarm", e)
        }
    }

    /** Notifies once for each reminder that became due. Main thread. */
    private fun checkDue() {
        if (!SavedMessages.loaded) return
        val now = System.currentTimeMillis()
        val reminders = SavedMessages.reminders()
        val due = reminders.filter { it.dueAt <= now }
        val firstRun = !settings.exists(KEY_NOTIFIED)
        val notified = settings.getString(KEY_NOTIFIED, "").split(',').filter { it.isNotEmpty() }.toMutableSet()
        // Each reminder once per due time; reminders that are gone or were moved are forgotten.
        val dueIds = due.map { "${it.key}@${it.dueAt}" }.toSet()
        var changed = notified.retainAll(dueIds)
        for (reminder in due) {
            if (!notified.add("${reminder.key}@${reminder.dueAt}")) continue
            changed = true
            // The first time, reminders that were already overdue were handled by other devices.
            if (!firstRun) notify(reminder)
        }
        val live = reminders.map { notificationId(it) }.toSet()
        posted.toList().filter { it !in live }.forEach { id ->
            posted.remove(id)
            runCatching { notifications().cancel(NOTIFICATION_TAG, id) }
        }
        if (changed || firstRun) settings.setString(KEY_NOTIFIED, notified.joinToString(","))
    }

    private fun notificationId(reminder: SavedMessage) = reminder.key.hashCode()

    private fun notify(reminder: SavedMessage) {
        try {
            val context = Utils.appContext
            val manager = notifications()
            if (Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled()) return
            @Suppress("DEPRECATION")
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Message reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                        description = "A message reminder you set is due"
                    },
                )
                Notification.Builder(context, CHANNEL_ID)
            } else {
                Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH)
            }
            val id = notificationId(reminder)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
            val icon = Utils.getResId("ic_notification_message_24dp", "drawable")
            val text = SavedUi.describe(reminder)
            val place = SavedUi.placeOf(reminder)
            builder
                .setSmallIcon(if (icon != 0) icon else android.R.drawable.stat_notify_chat)
                .setContentTitle(if (place != null) "Reminder from $place" else "Message reminder")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setShowWhen(true)
                .setWhen(reminder.dueAt)
                .setContentIntent(PendingIntent.getActivity(context, id, SavedUi.jumpIntent(context, reminder), flags))
            manager.notify(NOTIFICATION_TAG, id, builder.build())
            posted.add(id)
        } catch (e: Throwable) {
            logger.error("Couldn't show a reminder notification", e)
        }
    }

    // endregion

    private companion object {
        const val ACTION_DUE = "com.github.yutaplug.fixes.REMINDER_DUE"
        /** The standalone plugin's channel, kept so its notification settings carry over. */
        const val CHANNEL_ID = "messagereminders_due"
        const val NOTIFICATION_TAG = "MessageReminders"
        const val KEY_NOTIFIED = "reminders_notified"
        const val LEGACY_NOTIFIED = "notified"
        const val REFRESH_MAX_AGE_MS = 5 * 60_000L
    }
}
