package com.github.yutaplug.fixes.archivedthreads

import android.content.Context
import android.text.SpannableStringBuilder
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.await
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.discord.utilities.rest.RestAPI
import com.discord.utilities.search.network.state.SearchState
import com.discord.utilities.textprocessing.node.ChannelMentionNode
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.github.yutaplug.fixes.Fix
import java.util.Collections

/**
 * Archived threads after a restart. Discord's startup data (READY) only lists active threads, so once the app
 * restarts, an archived thread isn't in its channel store anymore: mentions of it show as #deleted-channel, and
 * tapping them (or anything else that opens a channel by id) does nothing, since Discord only waits for the channel
 * to appear and never loads it.
 *
 * Now a channel that isn't known is loaded (`GET /channels/{id}`) and added the way Discord adds a thread it opens
 * (`handleThreadCreateOrUpdate`): when a mention of it is drawn, so it gets its name, and when it's opened.
 *
 * Threads found by a search are in the store, but without permissions, so opening one went to the server's first
 * channel ([allowFoundThreads]).
 */
internal class ArchivedThreadsFix :
    Fix(
        "ArchivedThreadsFix",
        "Archived threads",
        "Archived threads no longer show as #deleted-channel after restarting the app, and open again when tapped, " +
            "also from search results. Inactive threads leave the channel list after the time in their archive settings.",
    ) {
    /** Channels being loaded, or that couldn't be (not a thread, no access, deleted): not asked for again. */
    private val asked = Collections.synchronizedSet(HashSet<Long>())

    /** Channels this fix is opening: Discord's own loading opens them through findAndSet again, which is left alone. */
    private val opening = Collections.synchronizedSet(HashSet<Long>())

    /**
     * Threads this fix added whose name the open chat hasn't drawn yet. Discord's chat list only redraws messages
     * whose own entry changed, and a channel name isn't part of one, so mentions already on screen kept showing
     * #deleted-channel (while tapping them worked).
     */
    private val unnamed = Collections.synchronizedSet(HashSet<Long>())

    override fun start(context: Context) {
        InactiveThreads.start(patcher)
        patcher.patch(
            ChannelMentionNode::class.java.getDeclaredMethod(
                "render",
                SpannableStringBuilder::class.java,
                ChannelMentionNode.RenderContext::class.java,
            ),
            Hook { call ->
                val node = call.thisObject as ChannelMentionNode<*>
                val names = (call.args[1] as ChannelMentionNode.RenderContext).channelNames
                val id = node.channelId
                if (id > 0 && names?.containsKey(id) != true && StoreStream.getChannels().getChannel(id) == null) load(id)
            },
        )
        patcher.patch(
            ChannelSelector::class.java.getDeclaredMethod("findAndSet", Context::class.java, java.lang.Long.TYPE),
            PreHook { call ->
                val id = call.args[1] as Long
                val context = call.args[0] as Context?
                if (id <= 0 || context == null || opening.remove(id)) return@PreHook
                if (StoreStream.getChannels().getChannel(id) != null) return@PreHook
                // Discord's way to open a thread it doesn't have: load it, add it, then this again.
                call.result = null
                (call.thisObject as ChannelSelector).findAndSetThread(context, id)
            },
        )
        patcher.patch(
            WidgetChatListAdapter::class.java.getDeclaredMethod("setData", WidgetChatListAdapter.Data::class.java),
            Hook { call ->
                if (unnamed.isEmpty()) return@Hook
                val names = (call.args[0] as WidgetChatListAdapter.Data).channelNames ?: return@Hook
                val named = synchronized(unnamed) { unnamed.filter { names.containsKey(it) }.also { unnamed.removeAll(it) } }
                if (named.isNotEmpty()) (call.thisObject as WidgetChatListAdapter).notifyDataSetChanged()
            },
        )
        patcher.patch(
            StoreStream::class.java.getDeclaredMethod("handleSearchFinish", SearchState::class.java),
            Hook { call -> allowFoundThreads(call.args[0] as SearchState) },
        )
        // Also when something else uses it (like opening a link): its findAndSet afterwards is left to Discord.
        patcher.patch(
            ChannelSelector::class.java.getDeclaredMethod("findAndSetThread", Context::class.java, java.lang.Long.TYPE),
            PreHook { call ->
                val id = call.args[1] as Long
                opening.add(id)
                // If loading fails, Discord never calls back; don't skip a later open of the same channel.
                Utils.mainThread.postDelayed({ opening.remove(id) }, OPEN_WAIT_MS)
            },
        )
    }

    override fun stop(context: Context) {
        InactiveThreads.stop()
        asked.clear()
        opening.clear()
        unnamed.clear()
    }

    /**
     * Works out your permissions in the threads a search found, on Discord's store thread. Discord adds these threads
     * to its channel store, but only updates permissions when a thread was started from the first result. Without
     * them, it took an archived thread for one you can't view and opened the server's first channel instead.
     */
    private fun allowFoundThreads(search: SearchState) {
        val threads = search.threads ?: return
        val channels = StoreStream.getChannels()
        val permissions = StoreStream.getPermissions()
        for (found in threads) {
            // Discord's stored copy, which is the one that gets opened.
            val thread = channels.`findChannelByIdInternal$app_productionGoogleRelease`(found.k()) ?: continue
            val known = permissions.`getPermissionsByChannelInternal$app_productionGoogleRelease`(thread.i())[thread.k()]
            if (known == null || known == 0L) permissions.handleChannelOrThreadCreateOrUpdate(thread)
        }
    }

    /** Loads channel [id] in the background and adds it if it's a thread. */
    private fun load(id: Long) {
        if (!asked.add(id)) return
        Utils.threadPool.execute {
            try {
                val (channel, error) = RestAPI.getApi().getChannel(id).await()
                if (channel != null && ChannelUtils.H(channel)) {
                    unnamed.add(id)
                    val selector = ChannelSelector.getInstance()
                    selector.dispatcher.schedule { selector.stream.handleThreadCreateOrUpdate(channel) }
                } else if (error != null) {
                    logger.verbose("Channel $id couldn't be loaded: $error")
                }
            } catch (e: Throwable) {
                logger.warn("Channel $id couldn't be loaded: ${e.message}")
            }
        }
    }

    private companion object {
        const val OPEN_WAIT_MS = 15_000L
    }
}
