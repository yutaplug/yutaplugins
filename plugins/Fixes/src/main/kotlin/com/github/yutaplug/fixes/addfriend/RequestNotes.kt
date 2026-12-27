package com.github.yutaplug.fixes.addfriend

import android.os.SystemClock
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.patcher.Hook
import com.aliucord.utils.SerializedName
import com.discord.stores.StoreStream
import com.discord.widgets.friends.FriendsListViewModel
import com.discord.widgets.friends.WidgetFriendsListAdapter
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R
import org.json.JSONArray
import java.util.Collections
import java.util.WeakHashMap

/**
 * The notes of pending friend requests, received and sent, under them in the friends list. 126.21 skips a
 * relationship's `note`, so they're asked for once pending requests are on screen, and followed from then on.
 * Everything but the request itself runs on the main thread.
 */
internal class RequestNotes(private val logger: Logger) {
    class Request(
        @SerializedName("id") val id: Long = 0,
        @SerializedName("type") val type: Int = 0,
        @SerializedName("note") val note: String? = null,
    )

    private var running = false

    /** Whose requests these are: they're other ones after switching accounts. */
    private var account = 0L

    /** By the other person's id, empty for a request without a note. */
    private var notes = HashMap<Long, String>()

    /** What changed while they were being loaded, which the answer may not have yet. Null while they aren't. */
    private var changedMeanwhile: HashMap<Long, String?>? = null
    private var loadedAt = 0L
    private var reloadAt = 0L

    /** The rows' note texts, each with its person's id as tag. Weak: the rows own them. */
    private val texts: MutableSet<TextView> = Collections.newSetFromMap(WeakHashMap())

    fun start(patcher: FixPatcher) {
        running = true
        patcher.patch(
            WidgetFriendsListAdapter.ItemPendingUser::class.java
                .getDeclaredMethod("onConfigure", Integer.TYPE, FriendsListViewModel.Item::class.java),
            Hook { call ->
                try {
                    val item = call.args[1] as? FriendsListViewModel.Item.PendingFriendRequest ?: return@Hook
                    show((call.thisObject as WidgetFriendsListAdapter.ItemPendingUser).itemView, item.user.id)
                } catch (e: Throwable) {
                    logger.error("Couldn't show a friend request's note", e)
                }
            },
        )
        GatewayAPI.onEvent("RELATIONSHIP_ADD", Request::class.java) { request ->
            Utils.mainThread.post { change(request.id, noteOf(request.type, request.note)) }
        }
        GatewayAPI.onEvent("RELATIONSHIP_REMOVE", Request::class.java) { request ->
            Utils.mainThread.post { change(request.id, null) }
        }
    }

    fun stop() {
        running = false
        try {
            val listeners = GatewayAPI::class.java.getMethod("getRegisteredEventListeners").invoke(GatewayAPI) as MutableList<*>
            val type = Class.forName("com.aliucord.api.GatewayAPI\$RegisteredEventListener").getMethod("getType")
            listeners.removeAll { it != null && type.invoke(it) == Request::class.java }
        } catch (e: Throwable) {
            logger.error("Couldn't remove the gateway listeners", e)
        }
        forget()
        for (text in ArrayList(texts)) text.visibility = View.GONE
        texts.clear()
    }

    private fun forget() {
        notes.clear()
        changedMeanwhile = null
        loadedAt = 0L
        reloadAt = 0L
    }

    // region rows

    private fun show(row: View, userId: Long) {
        val me = StoreStream.getUsers().me?.id ?: 0L
        if (me != account) {
            forget()
            account = me
        }
        val text = row.findViewById<TextView>(TEXT_ID) ?: addText(row) ?: return
        text.tag = userId
        texts.add(text)
        fill(text)
        loadIfNeeded(userId)
    }

    private fun fill(text: TextView) {
        val note = notes[text.tag as? Long ?: return].orEmpty()
        text.visibility = if (note.isEmpty()) View.GONE else View.VISIBLE
        text.text = note
    }

    /** Under "Incoming Friend Request", in the color of the name. */
    private fun addText(row: View): TextView? {
        val holder = row.findViewById<ViewGroup>(ThemeUi.resourceId("friends_list_item_text", "id")) ?: return null
        val context = row.context
        val text = TextView(context, null, 0, R.i.UiKit_TextView).apply {
            id = TEXT_ID
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, ThemeUi.dp(context, 4), 0, 0)
        }
        // Only matters once the texts are taller than the picture: keeps them off the next row's.
        val space = ThemeUi.dp(context, 12)
        holder.setPadding(holder.paddingLeft, space, holder.paddingRight, space)
        holder.addView(text, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return text
    }

    private fun refresh() {
        for (text in ArrayList(texts)) fill(text)
    }

    // endregion

    // region data

    private fun change(userId: Long, note: String?) {
        if (!running) return
        changedMeanwhile?.put(userId, note)
        if (note == null) notes.remove(userId) else notes[userId] = note
        refresh()
    }

    /** Again after a while too: requests that came while the app wasn't connected have no event. */
    private fun loadIfNeeded(userId: Long) {
        if (changedMeanwhile != null) return
        val now = SystemClock.elapsedRealtime()
        val due = if (notes.containsKey(userId)) reloadAt else Math.min(reloadAt, loadedAt + RETRY_MS)
        if (loadedAt != 0L && now < due) return
        val changes = HashMap<Long, String?>()
        changedMeanwhile = changes
        Utils.threadPool.execute {
            val loaded = try {
                parse(request())
            } catch (e: Throwable) {
                logger.error("Couldn't load the friend requests' notes", e)
                null
            }
            Utils.mainThread.post {
                // Not after the fix stopped or the account changed.
                if (changedMeanwhile !== changes) return@post
                changedMeanwhile = null
                loadedAt = SystemClock.elapsedRealtime()
                reloadAt = loadedAt + if (loaded == null) RETRY_MS else RELOAD_MS
                if (loaded == null) return@post
                for ((id, note) in changes) if (note == null) loaded.remove(id) else loaded[id] = note
                notes = loaded
                refresh()
            }
        }
    }

    private fun request(): JSONArray = Http.Request.newDiscordRNRequest("/users/@me/relationships", "GET").use { request ->
        request.setRequestTimeout(20_000).execute().use { response ->
            if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
            JSONArray(response.text())
        }
    }

    // endregion

    companion object {
        /** Only made when used: unit tests have no views. */
        private val TEXT_ID by lazy { View.generateViewId() }

        private const val INCOMING = 3
        private const val OUTGOING = 4

        private const val RETRY_MS = 30_000L
        private const val RELOAD_MS = 10 * 60_000L

        /** A pending request's note, empty without one, or null when it isn't a pending request. */
        fun noteOf(type: Int, note: String?): String? =
            if (type == INCOMING || type == OUTGOING) note.orEmpty().trim() else null

        /** The pending requests in Discord's list of relationships, with their notes. */
        fun parse(relationships: JSONArray): HashMap<Long, String> {
            val found = HashMap<Long, String>()
            var place = 0
            while (place < relationships.length()) {
                val one = relationships.optJSONObject(place++) ?: continue
                val id = one.optString("id").toLongOrNull() ?: continue
                noteOf(one.optInt("type"), if (one.isNull("note")) null else one.optString("note"))?.let { found[id] = it }
            }
            return found
        }
    }
}
