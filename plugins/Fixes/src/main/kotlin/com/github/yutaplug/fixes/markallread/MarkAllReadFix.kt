package com.github.yutaplug.fixes.markallread

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.fragment.app.FragmentActivity
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.utils.RxUtils.await
import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreStream
import com.discord.utilities.rest.RestAPI
import com.discord.widgets.guilds.list.GuildListItem
import com.discord.widgets.guilds.list.GuildListViewHolder
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.channellist.ChannelListParts
import rx.Observable
import rx.Subscription
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Mark all as read: holding the Direct Messages button at the top of the server list opens [MarkAllReadSheet], to
 * mark every unread DM or every unread server as read.
 *
 * Both go the way 126.21 marks one as read: a DM through `StoreMessageAck.ack` (what opening it does, which also
 * clears its unread state here right away), a server through `RestAPI.ackGuild` (the server menu's Mark As Read;
 * Discord then sends the read states back). They're sent one after another with a short gap, so marking many at once
 * doesn't run into Discord's rate limits.
 */
internal class MarkAllReadFix :
    Fix(
        "ReadAll",
        "Mark all as read",
        "Hold the Direct Messages button at the top of the server list to mark all your DMs, or all your servers, as read.",
    ) {
    override val alsoReplaces get() = listOf("ReadAllButton")

    /** Bumped when the fix stops, so marking that's still going on stops too. */
    @Volatile private var run = 0

    override fun start(context: Context) {
        run++
        patcher.patch(
            GuildListViewHolder.FriendsViewHolder::class.java.getDeclaredMethod("configure", GuildListItem.FriendsItem::class.java),
            Hook { call ->
                val button = (call.thisObject as GuildListViewHolder.FriendsViewHolder).itemView
                button.setOnLongClickListener { view ->
                    if (!started) return@setOnLongClickListener false
                    val screen = ChannelListParts.activityOf(view.context) ?: OpenActivities.front() as? FragmentActivity
                        ?: return@setOnLongClickListener false
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    MarkAllReadSheet(this@MarkAllReadFix).show(screen.supportFragmentManager, "FixesMarkAllRead")
                    true
                }
            },
        )
    }

    override fun stop(context: Context) {
        run++
    }

    /**
     * The unread DMs and servers right now, on the main thread: [done] gets (DM channel ids, server ids, the servers'
     * unread channels). Those channels include threads and forum posts (126.21 counts the active ones you can see),
     * which aren't in the channel store, so everything that isn't a known DM counts as a server's.
     */
    fun unread(done: (List<Long>, List<Long>, List<Long>) -> Unit) {
        Utils.threadPool.execute {
            val readStates = StoreStream.getReadStates()
            val channels = latest(readStates.unreadChannelIds).orEmpty()
            val guilds = latest(readStates.unreadGuildIds).orEmpty()
            val store = StoreStream.getChannels()
            val (dms, inServers) = channels.partition { id -> store.getChannel(id)?.let { ChannelUtils.B(it) } == true }
            Utils.mainThread.post { done(dms, guilds.toList(), inServers) }
        }
    }

    /** Marks [channelIds] (DMs) as read, one every [GAP_MS]. [done] runs on the main thread after the last one. */
    fun markDms(channelIds: List<Long>, done: () -> Unit) {
        val mine = run
        val acks = StoreStream.getMessageAck()
        var index = 0
        val next = object : Runnable {
            override fun run() {
                if (mine != run) return
                if (index >= channelIds.size) {
                    done()
                    return
                }
                acks.ack(channelIds[index++], false, false)
                Utils.mainThread.postDelayed(this, GAP_MS)
            }
        }
        Utils.mainThread.post(next)
    }

    /**
     * Marks [guildIds] as read. Their unread [channelIds] (threads and forum posts too, which Discord's server-wide
     * ack leaves unread) go first, up to their newest message, through the bulk ack newer Discord uses; then each
     * server's own ack, for the rest (like events). [done] gets how many servers failed, on the main thread.
     */
    fun markServers(guildIds: List<Long>, channelIds: List<Long>, done: (Int) -> Unit) {
        val mine = run
        Utils.threadPool.execute {
            ackChannels(channelIds)
            var failed = 0
            for (guildId in guildIds) {
                if (mine != run) return@execute
                val (_, error) = RestAPI.getApi().ackGuild(guildId).await()
                if (error != null) {
                    failed++
                    logger.warn("Couldn't mark server $guildId as read: ${error.message}")
                }
                Thread.sleep(GAP_MS)
            }
            Utils.mainThread.post { done(failed) }
        }
    }

    /**
     * `POST /read-states/ack-bulk` for [channelIds], each set to its newest message as 126.21 knows it (the id it
     * compares to find unreads). Sent [BULK_SIZE] at a time; Discord answers with the acks as gateway events, which
     * update the unread state here. Off the main thread.
     */
    private fun ackChannels(channelIds: List<Long>) {
        val newest = StoreStream.getMessagesMostRecent().mostRecentIds
        val entries = channelIds.mapNotNull { id ->
            val message = newest[id] ?: return@mapNotNull null
            if (message <= 0L) null else JSONObject().put("channel_id", id.toString()).put("message_id", message.toString())
        }
        var from = 0
        while (from < entries.size) {
            val until = Math.min(from + BULK_SIZE, entries.size)
            val body = JSONObject().put("read_states", JSONArray(entries.subList(from, until)))
            try {
                Http.Request.newDiscordRNRequest("/read-states/ack-bulk", "POST").use { request ->
                    request.setHeader("Content-Type", "application/json")
                    val response = request.executeWithBody(body.toString())
                    if (!response.ok()) logger.warn("Couldn't mark channels as read: HTTP ${response.statusCode}")
                }
            } catch (e: Throwable) {
                logger.warn("Couldn't mark channels as read: ${e.message}")
            }
            from = until
            if (from < entries.size) Thread.sleep(GAP_MS)
        }
    }

    /**
     * The current value of one of the read states' sets. They're BehaviorSubjects, which give it right away when
     * subscribed to; the subscription ends after it (they never complete, so waiting for that would hang).
     */
    private fun <T> latest(source: Observable<T>): T? {
        var value: T? = null
        val got = AtomicBoolean(false)
        val lock = Object()
        val subscription: Subscription = source.subscribe {
            synchronized(lock) {
                if (got.compareAndSet(false, true)) {
                    value = this
                    lock.notifyAll()
                }
            }
        }
        synchronized(lock) {
            if (!got.get()) lock.wait(2_000)
        }
        subscription.unsubscribe()
        return value
    }

    private companion object {
        const val GAP_MS = 250L
        const val BULK_SIZE = 100
    }
}
