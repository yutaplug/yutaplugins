package com.github.yutaplug.fixes.markallread

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.fragment.app.FragmentActivity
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

    /** The unread DMs and servers right now, on the main thread: [done] gets (DM channel ids, server ids). */
    fun unread(done: (List<Long>, List<Long>) -> Unit) {
        Utils.threadPool.execute {
            val readStates = StoreStream.getReadStates()
            val channels = latest(readStates.unreadChannelIds).orEmpty()
            val guilds = latest(readStates.unreadGuildIds).orEmpty()
            val store = StoreStream.getChannels()
            val dms = channels.filter { id -> store.getChannel(id)?.let { ChannelUtils.B(it) } == true }
            Utils.mainThread.post { done(dms, guilds.toList()) }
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

    /** Marks [guildIds] as read one after another. [done] gets how many failed, on the main thread. */
    fun markServers(guildIds: List<Long>, done: (Int) -> Unit) {
        val mine = run
        Utils.threadPool.execute {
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
    }
}
