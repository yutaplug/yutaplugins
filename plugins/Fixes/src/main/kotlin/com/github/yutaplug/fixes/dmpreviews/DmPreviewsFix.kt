package com.github.yutaplug.fixes.dmpreviews

import android.content.Context
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.wrappers.users.globalName
import com.discord.api.message.attachment.MessageAttachmentType
import com.discord.api.message.embed.EmbedType
import com.discord.models.domain.ModelMessageDelete
import com.discord.models.message.Message
import com.discord.models.user.CoreUser
import com.discord.stores.StoreStream
import com.discord.utilities.textprocessing.DiscordParser
import com.discord.utilities.textprocessing.MessagePreprocessor
import com.discord.utilities.textprocessing.MessageRenderContext
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemPrivate
import com.facebook.drawee.span.DraweeSpanStringBuilder
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.forwardlook.ForwardLook
import com.github.yutaplug.fixes.friendnicknames.FriendNicknamesFix
import java.util.Collections
import java.util.WeakHashMap
import com.discord.api.message.Message as ApiMessage
import com.discord.api.user.User as ApiUser

/**
 * The last message under each name in the DM list, like newer Discord, where 126.21 has the person's status or the
 * group's member count. That line stays for DMs without messages, while a message isn't loaded yet, and when the last
 * one is from someone you blocked.
 */
internal class DmPreviewsFix :
    Fix(
        "Glance",
        "DM previews",
        "Shows the last message under each name in the DM list, in groups too, like newer Discord. It takes the place " +
            "of the person's status and the group's member count.",
    ) {
    private val lineId by lazy { Utils.getResId("channels_list_item_private_desc", "id") }
    private val listId by lazy { Utils.getResId("channels_list", "id") }

    /** The lists that showed DMs, to fill in their rows again (main thread). */
    private val lists: MutableSet<WidgetChannelsListAdapter> = Collections.newSetFromMap(WeakHashMap())

    private val messages by lazy { LastMessages(logger, ::refresh) }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelPrivate::class.java
                .getDeclaredMethod("onConfigure", Integer.TYPE, ChannelListItem::class.java),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemPrivate ?: return@Hook
                val holder = call.thisObject as WidgetChannelsListAdapter.ItemChannelPrivate
                lists.add(WidgetChannelsListAdapter.ItemChannelPrivate.`access$getAdapter$p`(holder))
                try {
                    show(holder.itemView, item)
                } catch (e: Throwable) {
                    logger.error("Couldn't show a DM's last message", e)
                }
            },
        )
        // Once per message, on Discord's store thread. The stores' own handlers are short enough for ART to inline.
        val store = StoreStream::class.java
        patcher.patch(
            store.getDeclaredMethod("handleMessageCreate", ApiMessage::class.java),
            Hook { call ->
                val message = call.args[0] as ApiMessage
                // The ones only you can see aren't the DM's last message after a restart.
                if (message.m() != null || ((message.l() ?: 0L) and EPHEMERAL) != 0L) return@Hook
                Utils.mainThread.post { if (started) messages.onCreated(message) }
            },
        )
        patcher.patch(
            store.getDeclaredMethod("handleMessageUpdate", ApiMessage::class.java),
            Hook { call ->
                val message = call.args[0] as ApiMessage
                if (message.m() == null) Utils.mainThread.post { if (started) messages.onUpdated(message) }
            },
        )
        patcher.patch(
            store.getDeclaredMethod("handleMessageDelete", ModelMessageDelete::class.java),
            Hook { call ->
                val deleted = call.args[0] as ModelMessageDelete
                val ids = deleted.messageIds ?: return@Hook
                Utils.mainThread.post { if (started) messages.onDeleted(deleted.channelId, ids) }
            },
        )
        redrawLists()
    }

    override fun stop(context: Context) {
        lists.clear()
        messages.clear()
        redrawLists()
    }

    /** Posted, so the hooks were added or removed by then. */
    private fun redrawLists() {
        Utils.mainThread.post {
            for (activity in OpenActivities.all()) activity.findViewById<RecyclerView>(listId)?.adapter?.notifyDataSetChanged()
        }
    }

    private fun refresh(channels: Set<Long>) {
        for (list in ArrayList(lists)) {
            val items = list.internalData
            var i = 0
            while (i < items.size) {
                val item = items[i]
                if (item is ChannelListItemPrivate && item.channel.k() in channels) list.notifyItemChanged(i)
                i++
            }
        }
    }

    // region the line

    private fun show(row: View, item: ChannelListItemPrivate) {
        val channel = item.channel
        val newest = Math.max(StoreStream.getMessagesMostRecent().mostRecentIds[channel.k()] ?: 0L, channel.l())
        val message = messages.of(channel.k(), newest) ?: return
        val author = message.author ?: return
        if (StoreStream.getUserRelationships().relationships[author.id] == BLOCKED) return
        val line = row.findViewById<SimpleDraweeSpanTextView>(lineId) ?: return
        line.setDraweeSpanStringBuilder(lineOf(row.context, message, author))
        line.visibility = View.VISIBLE
    }

    private fun lineOf(context: Context, message: Message, author: ApiUser): DraweeSpanStringBuilder {
        val me = StoreStream.getUsers().me.id
        val name = if (author.id == me) "You" else nameOf(author)
        val other = message.mentions?.firstOrNull()
        val system = PreviewWords.system(
            message.type ?: 0,
            name,
            other?.let { if (it.id == me) "you" else nameOf(it) },
            other?.id == author.id,
        )
        if (system != null) return plain(system)

        val content = message.content?.let { PreviewWords.oneLine(it) } ?: ""
        val isGif = message.embeds?.firstOrNull()?.k() == EmbedType.GIFV && PreviewWords.isOnlyLink(content)
        val line = when {
            isGif -> plain("Sent a GIF")
            content.isEmpty() -> plain(withoutText(message))
            PreviewWords.hasMarkup(content) -> parse(context, content, message, me)
            else -> plain(content)
        }
        line.insert(0, "$name: ")
        return line
    }

    private fun plain(text: String) = DraweeSpanStringBuilder().apply { append(text) }

    /** Mentions, emojis and styles, by the parser Discord uses for the line above a reply. */
    private fun parse(context: Context, content: String, message: Message, me: Long): DraweeSpanStringBuilder {
        val names = HashMap<Long, String>()
        message.mentions?.forEach { names[it.id] = nameOf(it) }
        // Emojis stand still: a list of moving ones costs battery all the time it's open.
        val render = MessageRenderContext(context, me, false, names, StoreStream.getChannels().channelNames, emptyMap())
        val preprocessor = MessagePreprocessor(me, emptyList(), emptyList(), false, null)
        return DiscordParser.parseChannelMessage(context, content, render, preprocessor, DiscordParser.ParserOptions.REPLY, false)
    }

    private fun withoutText(message: Message): String {
        if (ForwardLook.isForward(message)) return "Forwarded a message"
        if (message.hasFlag(VOICE_MESSAGE)) return "Sent a voice message"
        var images = 0
        var videos = 0
        var others = 0
        message.attachments?.forEach {
            when (it.e()) {
                MessageAttachmentType.IMAGE -> images++
                MessageAttachmentType.VIDEO -> videos++
                else -> others++
            }
        }
        PreviewWords.files(images, videos, others)?.let { return it }
        message.stickerItems?.firstOrNull()?.let { return "Sent a sticker: ${it.e()}" }
        val embed = message.embeds?.firstOrNull()
        val title = embed?.j() ?: embed?.c()
        if (title != null && title.trim().isNotEmpty()) return PreviewWords.oneLine(title)
        return if (message.isLoading) "Thinking…" else "Sent a message"
    }

    /** The name the DM list shows for them: your nickname for a friend, or their display name. */
    private fun nameOf(user: ApiUser): String {
        (plugin.fixes.firstOrNull { it is FriendNicknamesFix } as FriendNicknamesFix?)?.nicknameOf(user.id)?.let { return it }
        // The message has the name from when it was sent.
        val now = StoreStream.getUsers().users[user.id] ?: CoreUser(user)
        return now.globalName?.takeIf { it.trim().isNotEmpty() } ?: now.username
    }

    // endregion

    private companion object {
        /** `RelationshipType.BLOCKED`. */
        const val BLOCKED = 2

        /** Message flags (docs.discord.food, "Message Flags"). */
        const val EPHEMERAL = 1L shl 6
        const val VOICE_MESSAGE = 1L shl 13
    }
}
