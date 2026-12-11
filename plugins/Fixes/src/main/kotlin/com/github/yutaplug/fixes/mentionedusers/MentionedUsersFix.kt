package com.github.yutaplug.fixes.mentionedusers

import android.content.Context
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import com.aliucord.Utils
import de.robv.android.xposed.XC_MethodHook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.await
import com.aliucord.wrappers.users.globalName
import com.discord.models.user.CoreUser
import com.discord.stores.StoreStream
import com.discord.stores.StoreUser
import com.discord.utilities.color.ColorCompat
import com.discord.utilities.rest.RestAPI
import com.discord.utilities.textprocessing.node.UserMentionNode
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import retrofit2.HttpException
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * A message only carries the names of the users it mentions when Discord sends them along, and Discord 126.21
 * draws any other mention as "@invalid-user". Those users are named from what the app knows (their server
 * nickname, display name or username), or fetched, after which the messages mentioning them are drawn again.
 * Users that don't exist anymore show as "@unknown-user", like on newer Discord.
 */
internal class MentionedUsersFix :
    Fix(
        "ValidUser",
        "Mentioned users",
        "Fixes mentions of users Discord hasn't loaded yet showing as @invalid-user.",
    ) {
    /** A chat message being drawn, to draw again once a user it mentions is fetched. */
    private class Drawing(val messageId: Long, val guildId: Long, val adapter: WeakReference<WidgetChatListAdapter>)

    private val drawing = ThreadLocal<Drawing?>()

    /** Users being fetched, with the messages waiting for them. */
    private val waiting = ConcurrentHashMap<Long, MutableList<Drawing>>()

    /** Users fetched here, until Discord's own user list (updated a moment later) has them. */
    private val fetched: MutableMap<Long, CoreUser> = Collections.synchronizedMap(
        object : LinkedHashMap<Long, CoreUser>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, CoreUser>?) = size > MAX_FETCHED
        },
    )

    /** Users Discord says don't exist. */
    private val unknown: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** When fetching a user last failed (uptime), so scrolling past it doesn't ask again and again. */
    private val failedAt = ConcurrentHashMap<Long, Long>()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                ChatListEntry::class.java,
            ),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val entry = param.args[1] as? MessageEntry ?: return
                    val message = entry.message
                    val guildId = message.guildId ?: StoreStream.getChannels().getChannel(message.channelId)?.i() ?: 0L
                    val chatRow = param.thisObject as WidgetChatListAdapterItemMessage
                    drawing.set(Drawing(message.id, guildId, WeakReference(chatRow.adapter)))
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    drawing.set(null)
                }
            },
        )
        patcher.patch(
            UserMentionNode::class.java.getDeclaredMethod(
                "render",
                SpannableStringBuilder::class.java,
                UserMentionNode.RenderContext::class.java,
            ),
            PreHook { call ->
                val node = call.thisObject as UserMentionNode<*>
                if (node.type != UserMentionNode.Type.USER) return@PreHook
                val renderContext = call.args[1] as? UserMentionNode.RenderContext ?: return@PreHook
                val builder = call.args[0] as SpannableStringBuilder
                val mentioned = node.userId
                val known = renderContext.userNames
                // Discord has the name already.
                if (known?.containsKey(mentioned) == true) return@PreHook

                val current = drawing.get()
                val name = nameOf(mentioned, current?.guildId ?: 0L)
                when {
                    // With the name in the message's own list, Discord draws the mention itself, tappable.
                    name != null && known != null && put(known, mentioned, name) -> return@PreHook
                    name != null -> drawMention(renderContext.context, builder, "@$name")
                    mentioned in unknown -> drawMention(renderContext.context, builder, "@unknown-user")
                    else -> {
                        drawMention(renderContext.context, builder, "@…")
                        fetch(mentioned, current)
                    }
                }
                call.result = null
            },
        )
    }

    override fun stop(context: Context) {
        waiting.clear()
        fetched.clear()
        failedAt.clear()
    }

    /** The name newer Discord shows for [userId]: server nickname, display name or username, if known. */
    private fun nameOf(userId: Long, guildId: Long): String? {
        if (guildId != 0L) {
            val nick = StoreStream.getGuilds().getMember(guildId, userId)?.nick
            if (nick != null && nick.trim().isNotEmpty()) return nick
        }
        val user = StoreStream.getUsers().users[userId] ?: fetched[userId] ?: return null
        if (user !== fetched[userId]) fetched.remove(userId)
        val display = user.globalName
        return if (display != null && display.trim().isNotEmpty()) display else user.username
    }

    /** False when Discord gave the message a list that can't be changed. */
    private fun put(list: MutableMap<Long, String>, id: Long, name: String): Boolean {
        return try {
            list[id] = name
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun fetch(userId: Long, message: Drawing?) {
        val failed = failedAt[userId]
        if (failed != null && SystemClock.uptimeMillis() - failed < RETRY_AFTER_MS) return
        var first = false
        val list = waiting.getOrPut(userId) {
            first = true
            ArrayList()
        }
        if (message != null) synchronized(list) { list.add(message) }
        if (first) Utils.threadPool.execute { load(userId) }
    }

    private fun load(userId: Long) {
        val (found, error) = RestAPI.getApi().userGet(userId).await()
        when {
            found != null -> {
                fetched[userId] = CoreUser(found)
                addToDiscord(found)
            }
            error is HttpException && error.a() == 404 -> unknown.add(userId)
            else -> {
                logger.warn("Could not fetch user $userId: $error")
                failedAt[userId] = SystemClock.uptimeMillis()
            }
        }
        val messages = waiting.remove(userId) ?: return
        Utils.mainThread.post { redraw(messages) }
    }

    /** Adds [user] to Discord's users, as Discord does with the users it fetches itself. */
    private fun addToDiscord(user: com.discord.api.user.User) {
        try {
            val users = StoreStream.getUsers()
            val notify = StoreUser.`access$getNotifyUserUpdated$p`(users)
            // By reflection: a Kotlin cast to a function type fails on Discord's renamed Kotlin runtime.
            val call = notify.javaClass.getMethod("invoke", Any::class.java)
            StoreUser.`access$getDispatcher$p`(users).schedule { call.invoke(notify, user) }
        } catch (e: Throwable) {
            logger.warn("Could not add user ${user.id} to Discord's users: $e")
        }
    }

    private fun redraw(messages: List<Drawing>) {
        val copy = synchronized(messages) { ArrayList(messages) }
        for (message in copy) {
            val chat = message.adapter.get() ?: continue
            val rows = chat.internalData
            val at = rows.indexOfFirst { it is MessageEntry && it.message.id == message.messageId }
            if (at >= 0) chat.notifyItemChanged(at)
        }
    }

    /** Draws [text] like Discord draws a mention it can't open. */
    private fun drawMention(context: Context, builder: SpannableStringBuilder, text: String) {
        val from = builder.length
        builder.append(text)
        val spans = arrayOf<Any>(
            StyleSpan(android.graphics.Typeface.BOLD),
            BackgroundColorSpan(themeColor(context, "theme_chat_mention_background")),
            ForegroundColorSpan(themeColor(context, "theme_chat_mention_foreground")),
        )
        for (span in spans) builder.setSpan(span, from, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun themeColor(context: Context, attr: String): Int = ThemeUi.color(context, attr, 0)

    private companion object {
        const val RETRY_AFTER_MS = 60_000L

        /** Fetched users kept at most; the least recently shown go first. */
        const val MAX_FETCHED = 500
    }
}
