package com.github.yutaplug.fixes.archivedthreads

import android.content.Context
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreStream
import com.discord.stores.StoreThreadsActiveJoined
import com.discord.utilities.SnowflakeUtils
import com.discord.utilities.threads.ThreadUtils
import com.discord.utilities.time.ClockFactory
import com.discord.utilities.time.TimeUtils
import com.discord.widgets.channels.list.WidgetChannelsListItemThreadActions
import com.discord.widgets.channels.list.WidgetThreadArchiveActions
import com.github.yutaplug.fixes.FixPatcher
import java.util.Locale

/**
 * Takes inactive threads out of the channel list. A thread's `auto_archive_duration` used to be when the server
 * archives it; now it's only how long the thread stays in the channel list, and the server archives it much later.
 * 126.21 waits for the server, so threads stayed listed long past the time in their archive settings.
 *
 * A thread stays listed while it's unread, mentions you or is open (Discord itself adds the open one back).
 */
internal object InactiveThreads {
    /** `archive_timestamp` to its time: the channel list is rebuilt often, and parsing dates is slow. */
    private val times = LruCache<String, Long>(200)

    /** Whether inactive threads are taken out right now. */
    @Volatile private var on = false

    fun start(patcher: FixPatcher) {
        on = true
        // Combines everything the channel list is built from, once per update of the list.
        val builder = Class.forName("com.discord.widgets.channels.list.WidgetChannelListModel\$Companion\$getSelectedGuildChannelList\$1")
        patcher.patch(
            builder.declaredMethods.first { it.name == "invoke" && it.returnType == Any::class.java },
            PreHook { call ->
                @Suppress("UNCHECKED_CAST")
                call.args[JOINED_THREADS] = listed(
                    call.args[JOINED_THREADS] as Map<Long, Map<Long, StoreThreadsActiveJoined.ActiveJoinedThread>>,
                    call.args[MENTION_COUNTS] as Map<Long, Int>,
                    call.args[UNREAD_CHANNELS] as Set<Long>,
                )
            },
        )
        patcher.patch(
            WidgetThreadArchiveActions::class.java.getDeclaredMethod("configureUI", WidgetThreadArchiveActions.Model::class.java),
            Hook { call ->
                val channel = (call.args[0] as WidgetThreadArchiveActions.Model?)?.channel ?: return@Hook
                (call.thisObject as WidgetThreadArchiveActions).view?.let { describe(it, channel) }
            },
        )
        patcher.patch(
            WidgetChannelsListItemThreadActions::class.java.getDeclaredMethod(
                "configureUI",
                WidgetChannelsListItemThreadActions.Model::class.java,
            ),
            Hook { call ->
                val channel = (call.args[0] as WidgetChannelsListItemThreadActions.Model?)?.channel ?: return@Hook
                val minutes = channel.B()?.c() ?: return@Hook
                val view = (call.thisObject as WidgetChannelsListItemThreadActions).view ?: return@Hook
                val name = ThreadUtils.INSTANCE.autoArchiveDurationName(view.context, minutes).lowercase(Locale.getDefault())
                text(view, "channels_list_item_thread_actions_archive_settings_subheader")?.text = "Hide after $name of inactivity"
            },
        )
    }

    fun stop() {
        on = false
        times.evictAll()
    }

    /** [joined] threads (by parent channel, then id) without the inactive ones, or as they are when this is off. */
    fun listed(
        joined: Map<Long, Map<Long, StoreThreadsActiveJoined.ActiveJoinedThread>>,
        mentions: Map<Long, Int>,
        unread: Set<Long>,
    ): Map<Long, Map<Long, StoreThreadsActiveJoined.ActiveJoinedThread>> {
        if (!on || joined.isEmpty()) return joined
        val newest = StoreStream.getMessagesMostRecent().mostRecentIds
        val now = ClockFactory.get().currentTimeMillis()

        var kept: HashMap<Long, Map<Long, StoreThreadsActiveJoined.ActiveJoinedThread>>? = null
        for ((parent, threads) in joined) {
            var left: LinkedHashMap<Long, StoreThreadsActiveJoined.ActiveJoinedThread>? = null
            for ((id, thread) in threads) {
                if (unread.contains(id) || (mentions[id] ?: 0) > 0) continue
                if (!isInactive(thread.channel, newest[id] ?: 0L, now)) continue
                val others = left ?: LinkedHashMap(threads).also { left = it }
                others.remove(id)
            }
            val others = left ?: continue
            val result = kept ?: HashMap(joined).also { kept = it }
            if (others.isEmpty()) result.remove(parent) else result[parent] = others
        }
        return kept ?: joined
    }

    private fun isInactive(thread: Channel, newestMessage: Long, now: Long): Boolean {
        val time = thread.B() ?: return false
        val stays = time.c() * MINUTE_MS
        // Pinned forum posts always stay.
        if (stays <= 0L || ChannelUtils.A(thread)) return false
        // The date is only parsed when the last message alone says it's inactive.
        return messageTime(thread, newestMessage) + stays <= now && changedTime(time.a()) + stays <= now
    }

    /** When the last message was sent. The stored thread's own last message isn't updated by new ones. */
    private fun messageTime(thread: Channel, newestMessage: Long): Long {
        val id = Math.max(thread.k(), Math.max(thread.l(), newestMessage))
        return (id ushr 22) + SnowflakeUtils.DISCORD_EPOCH
    }

    /** When it was last created, unarchived or given another duration, which count as activity too. */
    private fun changedTime(timestamp: String?): Long {
        if (timestamp == null) return 0L
        return times.get(timestamp) ?: TimeUtils.parseUTCDate(timestamp).also { times.put(timestamp, it) }
    }

    /** The Archive Settings sheet's texts, which still said the thread will archive at that time. */
    private fun describe(sheet: View, thread: Channel) {
        val time = thread.B() ?: return
        val newest = StoreStream.getMessagesMostRecent().mostRecentIds[thread.k()] ?: 0L
        val hides = Math.max(messageTime(thread, newest), changedTime(time.a())) + time.c() * MINUTE_MS
        text(sheet, "subtitle")?.text = when {
            ChannelUtils.A(thread) -> "Pinned posts stay in the channel list."
            hides <= ClockFactory.get().currentTimeMillis() -> "Inactive: hidden from the channel list until there's a new message."
            else -> "Hides from the channel list: ${readable(sheet.context, hides)}"
        }
        // The "Auto-archive" header has no id; it's right above the durations.
        val durations = sheet.findViewById<View>(Utils.getResId("auto_archive_sheet_duration_options", "id")) ?: return
        val rows = durations.parent as? ViewGroup ?: return
        (rows.getChildAt(rows.indexOfChild(durations) - 1) as? TextView)?.text = "Hide after inactivity"
    }

    private fun readable(context: Context, time: Long): CharSequence =
        TimeUtils.`toReadableTimeString$default`(context, time, null, 4, null)

    private fun text(view: View, id: String): TextView? = view.findViewById(Utils.getResId(id, "id"))

    private const val MINUTE_MS = 60_000L

    // The builder's arguments.
    private const val JOINED_THREADS = 3
    private const val MENTION_COUNTS = 8
    private const val UNREAD_CHANNELS = 9
}
