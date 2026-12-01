package com.github.yutaplug.fixes.leaderboard

import android.content.Context
import android.content.ContextWrapper
import android.graphics.PorterDuff
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ClickableSpan
import android.view.View
import androidx.core.content.res.ResourcesCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.wrappers.users.globalName
import com.discord.models.member.GuildMember
import com.discord.stores.StoreGuildMemberRequester
import com.discord.stores.StoreStream
import com.discord.utilities.color.ColorCompat
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemSystemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.github.yutaplug.fixes.Fix
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import rx.Subscription
import rx.functions.Action1
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/**
 * Renders the server leaderboard's system messages (message type 69, `GUILD_SPACE_MESSAGE`), which
 * Discord 126.21 shows as "Original message was deleted". Their details are in the message's
 * `guild_space_data`, a field 126.21's message model doesn't have, so it's read during parsing.
 */
internal class LeaderboardMessagesFix :
    Fix(
        "LeaderboardMessagesFix",
        "Leaderboard messages",
        "Shows the server gaming leaderboard's messages (a new week, a new 1st place, the weekly winner) " +
            "instead of \"Original message was deleted\".",
        // Message adapters Gson created before the fix started don't read the field until a restart.
        requiresRestart = true,
    ) {
    private val gson = Gson()
    private val lock = Any()

    /**
     * Api messages with `guild_space_data`, kept until a row asks for it: their ID may not be parsed yet when the
     * field is read. Only leaderboard messages have the field, so this stays small.
     */
    private val pending = ArrayList<Pair<com.discord.api.message.Message, String>>()

    /** `guild_space_data` by message ID. */
    private val byId = object : LinkedHashMap<Long, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String>?) = size > MAX_MESSAGES
    }

    /** Gson adapters of api messages, with the field map they had before [GuildSpaceField] was added. */
    private val adapters = WeakHashMap<Any, Map<*, *>>()
    private val requested = Collections.synchronizedSet(HashSet<Long>())
    private val boundFields = ReflectiveTypeAdapterFactory.Adapter::class.java.declaredFields
        .single { Map::class.java.isAssignableFrom(it.type) }
        .apply { isAccessible = true }

    @Volatile private var running = false

    override fun start(context: Context) {
        running = true
        try {
            patchParsing()
            patchRows()
        } catch (error: Throwable) {
            stop(context)
            throw error
        }
    }

    override fun stop(context: Context) {
        running = false
        patcher.unpatchAll()
        synchronized(lock) {
            for ((adapter, fields) in adapters) {
                try {
                    boundFields.set(adapter, fields)
                } catch (error: Exception) {
                    logger.error("Could not restore a message adapter", error)
                }
            }
            adapters.clear()
            pending.clear()
            byId.clear()
        }
        requested.clear()
        synchronized(waitingRows) {
            for (watch in userWatches.values) watch.unsubscribe()
            userWatches.clear()
            waitingRows.clear()
        }
    }

    private fun patchParsing() {
        // Teach each Gson adapter of api messages the guild_space_data field when it's constructed: once per type and
        // Gson instance, after its fields are built. Don't hook a method Gson calls recursively (read(), or the
        // factory's create(), which builds the adapters of every field type): each hooked level adds several
        // reflection frames, and on Android 7 that overflowed the stack and crashed Discord on startup.
        patcher.patch(
            ReflectiveTypeAdapterFactory.Adapter::class.java.declaredConstructors.single(),
            Hook { call ->
                val adapter = call.thisObject as? ReflectiveTypeAdapterFactory.Adapter<*> ?: return@Hook
                try {
                    addField(adapter)
                } catch (error: Throwable) {
                    logger.error("Could not read leaderboard messages", error)
                }
            },
        )
    }

    private fun addField(adapter: ReflectiveTypeAdapterFactory.Adapter<*>) {
        val fields = boundFields.get(adapter) as? Map<*, *> ?: return
        if (fields is FieldMap || fields.containsKey(KEY)) return
        if (!MESSAGE_FIELDS.all { fields.containsKey(it) }) return
        synchronized(lock) {
            if (!running || adapters.containsKey(adapter)) return
            @Suppress("UNCHECKED_CAST")
            val withField = FieldMap(fields as Map<String, ReflectiveTypeAdapterFactory.a>)
            withField[KEY] = GuildSpaceField()
            boundFields.set(adapter, withField)
            adapters[adapter] = fields
        }
    }

    /** `guild_space_data` of [id], moving parsed messages from [pending] to [byId] now that their IDs are read. */
    private fun dataOf(id: Long): String? = synchronized(lock) {
        val iterator = pending.iterator()
        while (iterator.hasNext()) {
            val (api, data) = iterator.next()
            val apiId = api.o()
            // 0 while that message is still being parsed.
            if (apiId != 0L) {
                byId[apiId] = data
                iterator.remove()
            }
        }
        byId[id]
    }

    private fun patchRows() {
        patcher.patch(
            WidgetChatListAdapterItemSystemMessage::class.java,
            "onConfigure",
            arrayOf(Int::class.javaPrimitiveType!!, ChatListEntry::class.java),
            Hook { call ->
                val entry = call.args[1] as? MessageEntry ?: return@Hook
                val message = entry.message
                if (message.type != MESSAGE_TYPE) return@Hook
                val data = dataOf(message.id) ?: return@Hook
                val item = call.thisObject as WidgetChatListAdapterItemSystemMessage
                try {
                    configure(item, LeaderboardEvent.parse(data) ?: return@Hook)
                } catch (error: Throwable) {
                    logger.error("Could not show a leaderboard message", error)
                }
            },
        )
    }

    private fun configure(item: WidgetChatListAdapterItemSystemMessage, event: LeaderboardEvent) {
        val template = event.template() ?: return
        val binding = WidgetChatListAdapterItemSystemMessage.`access$getBinding$p`(item)
        val data = WidgetChatListAdapterItemSystemMessage.`access$getAdapter$p`(item).data
        val guildId = data.guildId
        val channelId = data.channelId
        val textView = binding.h
        val context = textView.context
        val nameColor = ColorCompat.getThemedColor(context, Utils.getResId("colorHeaderPrimary", "attr"))

        val text = SpannableStringBuilder(template)
        replaceName(item, text, LeaderboardEvent.NAME, event.userId, guildId, channelId, nameColor)
        if (event.event == LeaderboardEvent.LEADER_CHANGED) {
            replaceName(item, text, LeaderboardEvent.PREVIOUS_NAME, event.secondaryUserId, guildId, channelId, nameColor)
        }
        textView.text = text

        trophy(context)?.let {
            it.setColorFilter(
                ColorCompat.getThemedColor(context, Utils.getResId("colorInteractiveNormal", "attr")),
                PorterDuff.Mode.SRC_IN,
            )
            binding.f.setImageDrawable(it)
        }
    }

    /**
     * Puts the user's server name where [placeholder] is, in their role color, opening their profile. A user the app
     * hasn't loaded (not an author of a loaded message, or not a member Discord sent yet) is asked for, shows as
     * "Unknown User" until then, and [item]'s row is drawn again once they arrive: Discord only redraws rows for
     * their messages' authors, so the name used to stay empty.
     */
    private fun replaceName(
        item: WidgetChatListAdapterItemSystemMessage,
        text: SpannableStringBuilder,
        placeholder: String,
        userId: Long?,
        guildId: Long,
        channelId: Long,
        defaultColor: Int,
    ) {
        // On a String, not the CharSequence extension, which walks an IntProgression (see CLAUDE.md).
        val start = text.toString().indexOf(placeholder)
        if (start < 0) return
        val member = if (userId == null) null else StoreStream.getGuilds().members[guildId]?.get(userId)
        val user = if (userId == null) null else StoreStream.getUsers().users[userId]
        if (userId != null && user == null) {
            requestMember(guildId, userId)
            redrawWhenLoaded(item, userId)
        }
        val name = member?.nick?.takeIf { it.trim().isNotEmpty() }
            ?: user?.globalName?.takeIf { it.trim().isNotEmpty() }
            ?: user?.username
            ?: UNKNOWN_USER
        text.replace(start, start + placeholder.length, name)
        if (userId == null || user == null) return
        val span = NameSpan(userId, channelId, guildId, GuildMember.getColor(member, defaultColor))
        text.setSpan(span, start, start + name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** Rows waiting for a user to load, by user ID, and the one subscription per user that tells them. */
    private val waitingRows = HashMap<Long, MutableList<WeakReference<WidgetChatListAdapterItemSystemMessage>>>()
    private val userWatches = HashMap<Long, Subscription>()

    private fun redrawWhenLoaded(item: WidgetChatListAdapterItemSystemMessage, userId: Long) {
        synchronized(waitingRows) {
            val rows = waitingRows.getOrPut(userId) { ArrayList() }
            if (rows.none { it.get() === item }) rows.add(WeakReference(item))
            if (userWatches.containsKey(userId)) return
        }
        try {
            var watch: Subscription? = null
            watch = StoreStream.getUsers().observeUser(userId).W(
                Action1 { user ->
                    if (user == null) return@Action1
                    watch?.unsubscribe()
                    Utils.mainThread.post { redrawRows(userId) }
                },
                Action1<Throwable> { },
            )
            synchronized(waitingRows) {
                // The user can be there already (the watch then ran during W, before watch was set).
                if (waitingRows.containsKey(userId)) userWatches[userId] = watch else watch.unsubscribe()
            }
        } catch (error: Throwable) {
            logger.error("Could not wait for a leaderboard user", error)
        }
    }

    /** Draws the rows that showed "Unknown User" for [userId] again, now that the user is loaded. */
    private fun redrawRows(userId: Long) {
        val rows = synchronized(waitingRows) {
            userWatches.remove(userId)?.unsubscribe()
            waitingRows.remove(userId)
        } ?: return
        for (ref in rows) {
            val item = ref.get() ?: continue
            val position = item.adapterPosition
            if (position < 0) continue
            try {
                WidgetChatListAdapterItemSystemMessage.`access$getAdapter$p`(item).notifyItemChanged(position)
            } catch (error: Throwable) {
                logger.error("Could not redraw a leaderboard message", error)
            }
        }
    }

    /** Loads a user who isn't cached, like Discord does for message authors; the row updates when they arrive. */
    private fun requestMember(guildId: Long, userId: Long) {
        if (guildId == 0L || !requested.add(userId)) return
        try {
            val companion = StoreStream::class.java.getDeclaredField("Companion").get(null)!!
            val requester = companion.javaClass.getMethod("getGuildMemberRequester").invoke(companion)
                as StoreGuildMemberRequester
            requester.queueRequest(guildId, userId)
            requester.performQueuedRequests()
        } catch (error: Throwable) {
            logger.error("Could not load a leaderboard user", error)
        }
    }

    private fun trophy(context: Context) = resources?.let { res ->
        val id = res.getIdentifier("ic_leaderboard_trophy_24dp", "drawable", "com.github.yutaplug.fixes")
        if (id == 0) null else ResourcesCompat.getDrawable(res, id, context.theme)?.mutate()
    }

    /** Marks a message adapter's field map that already has [GuildSpaceField]. */
    private class FieldMap(fields: Map<String, ReflectiveTypeAdapterFactory.a>) :
        LinkedHashMap<String, ReflectiveTypeAdapterFactory.a>(fields)

    /** Reads `guild_space_data` into [pending]; never written back. */
    private inner class GuildSpaceField : ReflectiveTypeAdapterFactory.a(KEY, false, true) {
        override fun a(reader: JsonReader, value: Any) {
            val json = gson.d<JsonElement>(reader, JsonElement::class.java)?.toString() ?: return
            if (!running || json == "null") return
            val message = value as? com.discord.api.message.Message ?: return
            synchronized(lock) {
                if (pending.size >= MAX_PENDING) pending.removeAt(0)
                pending.add(Pair(message, json))
            }
        }

        override fun b(writer: JsonWriter, value: Any) {}

        override fun c(value: Any) = false
    }

    private class NameSpan(
        private val userId: Long,
        private val channelId: Long,
        private val guildId: Long,
        private val color: Int,
    ) : ClickableSpan() {
        override fun onClick(widget: View) {
            // The tapped screen: Aliucord's appActivity can be a screen that was already closed.
            var context: Context? = widget.context
            while (context is ContextWrapper && context !is FragmentActivity) context = context.baseContext
            val activity = context as? FragmentActivity ?: Utils.appActivity
            WidgetUserSheet.show(
                userId,
                channelId.takeIf { it != 0L },
                activity.supportFragmentManager,
                guildId.takeIf { it != 0L },
            )
        }

        override fun updateDrawState(ds: TextPaint) {
            ds.color = color
            ds.isUnderlineText = false
        }
    }

    private companion object {
        const val MESSAGE_TYPE = 69
        const val KEY = "guild_space_data"
        const val MAX_MESSAGES = 500
        const val MAX_PENDING = 100

        /** What Discord shows for a user it can't find. */
        const val UNKNOWN_USER = "Unknown User"

        /** Fields only Discord's message models have, to tell their Gson adapters apart. */
        val MESSAGE_FIELDS = arrayOf("referenced_message", "mention_everyone", "sticker_items", "role_subscription_data")
    }
}
