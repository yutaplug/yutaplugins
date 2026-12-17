package com.github.yutaplug.fixes.searchpreview

import com.discord.api.channel.Channel
import com.discord.models.guild.Guild
import com.discord.models.message.Message
import com.discord.stores.StoreMessageReplies
import com.discord.stores.StoreStream
import com.discord.utilities.embed.InviteEmbedModel
import com.discord.utilities.rx.ObservableCombineLatestOverloadsKt
import com.discord.utilities.rx.ObservableExtensionsKt
import com.discord.widgets.botuikit.ComponentChatListState
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.model.WidgetChatListModelMessages
import rx.Observable

/** What Discord's chat list shows: the preview's rows, newest first. */
internal class PreviewData(
    private val channel: Channel,
    private val rows: List<ChatListEntry>,
    private val names: Map<Long, String>,
    private val myRoles: Set<Long>,
    private val myId: Long,
) : WidgetChatListAdapter.Data {
    private val server: Guild? = StoreStream.getGuilds().getGuild(channel.i())

    override fun getChannelId() = channel.k()

    override fun getChannelNames() = names

    override fun getGuild() = server

    override fun getGuildId() = channel.i()

    override fun getList() = rows

    override fun getMyRoleIds() = myRoles

    override fun getNewMessagesMarkerMessageId() = 0L

    override fun getOldestMessageId() = 0L

    override fun getUserId() = myId

    override fun isSpoilerClickAllowed() = true
}

/**
 * Turns messages into chat rows with Discord's own function for the chat (`WidgetChatListModelMessages.get`'s), so
 * dates, grouping, replies and the options of Fixes that change those look the same as in the channel.
 */
internal object PreviewRows {
    private const val BLOCKED = 2
    private const val REPLY = 19
    private const val THREAD_START = 21

    private val builder = Class.forName("com.discord.widgets.chat.list.model.WidgetChatListModelMessages\$Companion\$get\$1")
    private val newBuilder = builder.getDeclaredConstructor(Channel::class.java).apply { isAccessible = true }
    private val build = builder.getMethod("invoke", *Array(ARGUMENTS) { Any::class.java })

    private const val ARGUMENTS = 15

    private val metadata =
        WidgetChatListModelMessages.MessagesWithMetadata::class.java.getField("Companion").get(null)
            as WidgetChatListModelMessages.MessagesWithMetadata.Companion

    /** Kotlin can't call Discord's version with the default arguments. */
    private val observeInvites = InviteEmbedModel.Companion::class.java.declaredMethods.first { it.name == "observe\$default" }

    @Suppress("UNCHECKED_CAST")
    private fun invites(): Observable<InviteEmbedModel> {
        val companion = InviteEmbedModel::class.java.getField("Companion").get(null)
        return observeInvites.invoke(null, companion, null, null, null, null, 15, null) as Observable<InviteEmbedModel>
    }

    /** The rows of [messages] (oldest first), made again when something in them changes, like a member's name. */
    fun observe(channel: Channel, messages: List<Message>, older: ChatListEntry?): Observable<PreviewData> {
        val replies = repliesOf(messages)
        val function = newBuilder.newInstance(channel)
        val settings = StoreStream.getUserSettings()
        val myId = StoreStream.getUsers().me.id
        val rows = ObservableCombineLatestOverloadsKt.combineLatest(
            metadata.get(messages),
            StoreStream.getChannels().observeChannel(channel.u()),
            StoreStream.getUserRelationships().observeForType(BLOCKED),
            StoreStream.getChat().observeExpandedBlockedMessageIds(),
            StoreStream.getGuilds().observeGuildMembers(channel.i()),
            // No "new messages" line.
            j0.l.e.k(0L),
            StoreStream.getGuilds().observeRoles(channel.i()),
            // Your permissions are only used for the wave button under join messages, which is left out.
            j0.l.e.k<Long?>(null),
            settings.observeIsAnimatedEmojisEnabled(false),
            settings.observeIsAutoPlayGifsEnabled(false),
            settings.observeIsRenderEmbedsEnabled(),
            j0.l.e.k(myId),
            ComponentChatListState.INSTANCE.observeChatListComponentState(),
            invites(),
            j0.l.e.k(true),
        ) { found, parent, blocked, expanded, members, marker, roles, permissions, emojis, gifs, embeds, me, components, invite, purchases ->
            val complete = WidgetChatListModelMessages.MessagesWithMetadata(
                found.messages,
                found.messageState,
                found.messageThreads,
                found.threadCountsAndLatestMessages,
                replies,
                replies,
            )
            build.invoke(
                function, complete, parent, blocked, expanded, members, marker, roles, permissions, emojis, gifs, embeds, me,
                components, invite, purchases,
            ) as WidgetChatListModelMessages
        }
        // RxJava's combineLatest.
        val data = Observable.j(rows, StoreStream.getChannels().observeNames()) { made, names ->
            val mine = made.guildMembers?.get(myId)?.roles
            PreviewData(
                channel,
                if (older == null) made.items else made.items + older,
                names,
                if (mine == null) emptySet() else HashSet(mine),
                myId,
            )
        }
        return ObservableExtensionsKt.ui(ObservableExtensionsKt.computationLatest(data))
    }

    /** The messages replied to, which come with the replies. */
    private fun repliesOf(messages: List<Message>): Map<Long, StoreMessageReplies.MessageState> {
        val loaded = messages.associateBy { it.id }
        val replies = HashMap<Long, StoreMessageReplies.MessageState>()
        for (message in messages) {
            if (message.type != REPLY && message.type != THREAD_START) continue
            val id = message.messageReference?.c() ?: continue
            val target = message.referencedMessage?.let { Message(it) } ?: loaded[id]
            replies[id] = if (target == null) {
                StoreMessageReplies.MessageState.Unloaded.INSTANCE
            } else {
                StoreMessageReplies.MessageState.Loaded(target)
            }
        }
        return replies
    }
}
