package com.github.yutaplug.fixes.hideblocked

import android.util.JsonReader
import android.util.JsonToken
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.SerializedName
import com.discord.models.domain.ModelPayload
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserRelationships
import com.github.yutaplug.fixes.Fix

/**
 * The people you ignored in newer Discord, treated by the chat like blocked ones. 126.21 skips a relationship's
 * `user_ignored`, so the list is asked for once per connection and followed from then on.
 *
 * The chat's rows are made by one function, which gets the blocked people as a map each time: the ignored ones are
 * added to that map only, so the rest of the app (profiles, stages, reports) doesn't take them for blocked.
 */
internal class IgnoredPeople(private val fix: Fix) {
    class Relationship(
        @SerializedName("id") val id: Long = 0,
        @SerializedName("user_ignored") val ignored: Boolean = false,
    )

    class RemovedRelationship(@SerializedName("id") val id: Long = 0)

    /** One request for the list, with what changed while it was on its way. */
    private class Load(val account: Long) {
        val changes = HashMap<Long, Boolean>()
        var failures = 0
    }

    /** Blocked and ignored people together, for the two lists it was made from. */
    private class Merged(val blocked: Map<*, *>, val ignored: Set<Long>, val all: Map<Any?, Any?>)

    @Volatile private var isOn = false

    /** Never changed, only replaced, with this object's lock held. */
    @Volatile private var ignored: Set<Long> = emptySet()
    private var account = 0L
    private var loading: Load? = null
    private var hasLoaded = false

    @Volatile private var merged: Merged? = null
    private var refreshes = 0L

    private val firstLoad = Runnable {
        if (synchronized(this) { isOn && !hasLoaded && loading == null }) load(myId())
    }

    fun start(on: Boolean) {
        val build = Class.forName("com.discord.widgets.chat.list.model.WidgetChatListModelMessages\$Companion\$get\$1")
            .declaredMethods.first { it.name == "invoke" && it.parameterTypes[BLOCKED_ARGUMENT] == Map::class.java }
        fix.patcher.patch(
            build,
            PreHook { call ->
                val people = ignored
                if (!isOn || people.isEmpty()) return@PreHook
                call.args[BLOCKED_ARGUMENT] = together(call.args[BLOCKED_ARGUMENT] as? Map<*, *> ?: return@PreHook, people)
            },
        )
        // Once per new connection, also after switching accounts.
        fix.patcher.patch(
            StoreUserRelationships::class.java.getDeclaredMethod("handleConnectionOpen", ModelPayload::class.java),
            Hook { call -> if (isOn) load((call.args[0] as ModelPayload).me?.id ?: 0L) },
        )
        // At startup the connection usually comes a moment later, and loads the list then.
        if (on) turnOn(CONNECTION_MS)
    }

    fun turn(on: Boolean) {
        if (on) turnOn(0L) else stop()
        refreshChat()
    }

    fun stop() {
        Utils.mainThread.removeCallbacks(firstLoad)
        if (isOn) unlisten()
        synchronized(this) {
            isOn = false
            ignored = emptySet()
            loading = null
            hasLoaded = false
            merged = null
        }
    }

    private fun turnOn(loadIn: Long) {
        if (isOn) return
        synchronized(this) {
            isOn = true
            account = myId()
            // The last known ones, so the first chat doesn't show them until the list is there.
            ignored = saved(account)
        }
        GatewayAPI.onEvent("RELATIONSHIP_ADD", Relationship::class.java) { change(it.id, it.ignored) }
        GatewayAPI.onEvent("RELATIONSHIP_UPDATE", Relationship::class.java) { change(it.id, it.ignored) }
        GatewayAPI.onEvent("RELATIONSHIP_REMOVE", RemovedRelationship::class.java) { change(it.id, false) }
        Utils.mainThread.postDelayed(firstLoad, loadIn)
    }

    private fun unlisten() {
        try {
            val listeners = GatewayAPI::class.java.getMethod("getRegisteredEventListeners").invoke(GatewayAPI) as MutableList<*>
            val type = Class.forName("com.aliucord.api.GatewayAPI\$RegisteredEventListener").getMethod("getType")
            listeners.removeAll {
                it != null && type.invoke(it).let { its ->
                    its == Relationship::class.java || its == RemovedRelationship::class.java
                }
            }
        } catch (e: Throwable) {
            fix.logger.error("Couldn't remove the gateway listeners", e)
        }
    }

    private fun myId(): Long = StoreStream.getUsers().me?.id ?: 0L

    // region chat

    /** Kept until either list changes: the rows are made again with each new message. */
    private fun together(blocked: Map<*, *>, people: Set<Long>): Map<Any?, Any?> {
        merged?.let { if (it.blocked === blocked && it.ignored === people) return it.all }
        val all = HashMap<Any?, Any?>(blocked)
        for (id in people) if (!all.containsKey(id)) all[id] = BLOCKED
        merged = Merged(blocked, people, all)
        return all
    }

    /**
     * Has the open chat make its rows again, which it does when the blocked messages you opened change. No message has
     * these ids. They take turns, so that two changes shortly after each other don't cancel each other out.
     */
    fun refreshChat() {
        val id = synchronized(this) { 1L + refreshes++ % 3L }
        StoreStream.getChat().toggleBlockedMessageGroup(id)
    }

    // endregion

    // region list

    private fun change(userId: Long, isIgnored: Boolean) {
        synchronized(this) {
            if (!isOn) return
            loading?.changes?.put(userId, isIgnored)
            if (ignored.contains(userId) == isIgnored) return
            val changed = HashSet(ignored)
            if (isIgnored) changed.add(userId) else changed.remove(userId)
            ignored = changed
            save()
        }
        refreshChat()
    }

    private fun load(userId: Long) {
        if (userId == 0L) return
        val load = Load(userId)
        val switched = synchronized(this) {
            if (!isOn) return
            loading = load
            val other = account != userId
            if (other) {
                account = userId
                ignored = saved(userId)
            }
            other
        }
        if (switched) refreshChat()
        ask(load)
    }

    private fun ask(load: Load) {
        Utils.threadPool.execute {
            if (synchronized(this) { loading !== load }) return@execute
            try {
                val found = request()
                val differs = synchronized(this) {
                    // Turned off, or another account's connection came.
                    if (loading !== load) return@execute
                    loading = null
                    hasLoaded = true
                    for ((id, isIgnored) in load.changes) if (isIgnored) found.add(id) else found.remove(id)
                    if (found == ignored) {
                        false
                    } else {
                        ignored = found
                        save()
                        true
                    }
                }
                if (differs) refreshChat()
            } catch (e: Throwable) {
                fix.logger.warn("Couldn't load who you ignored: ${e.message}")
                if (++load.failures <= MAX_RETRIES) {
                    Utils.mainThread.postDelayed({ ask(load) }, RETRY_MS)
                } else {
                    synchronized(this) { if (loading === load) loading = null }
                }
            }
        }
    }

    /** Reads only what's needed: the list has every friend, request and blocked person, each with their profile. */
    private fun request(): HashSet<Long> =
        Http.Request.newDiscordRNRequest("/users/@me/relationships", "GET").use { request ->
            val response = request.setRequestTimeout(TIMEOUT_MS).execute()
            if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
            val found = HashSet<Long>()
            JsonReader(response.stream().reader().buffered()).use { json ->
                json.beginArray()
                while (json.hasNext()) {
                    var id = 0L
                    var isIgnored = false
                    json.beginObject()
                    while (json.hasNext()) {
                        val name = json.nextName()
                        if (name == "id") {
                            id = json.nextString().toLong()
                        } else if (name == "user_ignored" && json.peek() == JsonToken.BOOLEAN) {
                            isIgnored = json.nextBoolean()
                        } else {
                            json.skipValue()
                        }
                    }
                    json.endObject()
                    if (isIgnored) found.add(id)
                }
                json.endArray()
            }
            found
        }

    /** Saved as "account:id,id". Called with the lock held. */
    private fun save() = fix.settings.setString(SAVED, "$account:${ignored.joinToString(",")}")

    private fun saved(userId: Long): Set<Long> {
        val text = fix.settings.getString(SAVED, "") ?: return emptySet()
        if (userId == 0L || !text.startsWith("$userId:")) return emptySet()
        val ids = HashSet<Long>()
        for (id in text.substring(text.indexOf(':') + 1).split(",")) id.toLongOrNull()?.let { ids.add(it) }
        return ids
    }

    // endregion

    private companion object {
        /** Which argument of the function that makes the rows is the blocked people, by id. */
        const val BLOCKED_ARGUMENT = 2

        /** `ModelUserRelationship.TYPE_BLOCKED`. */
        const val BLOCKED = 2

        const val SAVED = "hideIgnoredPeople"
        const val CONNECTION_MS = 10_000L
        const val RETRY_MS = 30_000L
        const val MAX_RETRIES = 2
        const val TIMEOUT_MS = 20_000
    }
}
