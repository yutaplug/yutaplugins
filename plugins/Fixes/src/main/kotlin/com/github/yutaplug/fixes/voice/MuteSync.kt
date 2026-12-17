package com.github.yutaplug.fixes.voice

import android.util.Base64
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.Hook
import com.aliucord.utils.SerializedName
import com.discord.stores.StoreMediaSettings
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.PreloadedSettings
import com.github.yutaplug.fixes.ProtoMessage

/**
 * With [SYNC] on, the people you mute for yourself in calls are the same on all your devices. Newer Discord saves them
 * to the account ([SavedMutes]); 126.21 only keeps them on the phone.
 *
 * What both had after the last sync is remembered, with the account it was for. Whoever differs from it on the phone
 * was changed here and is sent, everyone else becomes what the account says. So a change made without a connection, or
 * with the option off, isn't lost, and the first sync keeps the mutes of both.
 *
 * It syncs at startup, after a tap on Mute, when a voice channel is joined and when Discord says another device changed
 * the settings. Volumes aren't synced: how Discord's saved ones compare to 126.21's isn't documented.
 */
internal class MuteSync(
    private val patcher: FixPatcher,
    private val logger: Logger,
    private val settings: SettingsAPI,
) {
    @Volatile private var running = false

    /** The thread that's applying the account's mutes, whose changes aren't the user's. */
    @Volatile private var applying: Thread? = null
    private val syncSoon = Runnable { Utils.threadPool.execute { sync(0) } }

    fun start() {
        running = true
        current = this
        patcher.patch(
            StoreMediaSettings::class.java.getDeclaredMethod("toggleUserMuted", Long::class.javaPrimitiveType),
            Hook { if (Thread.currentThread() !== applying) syncIn(1_000L) },
        )
        patcher.patch(
            StoreMediaSettings::class.java.getDeclaredMethod("handleVoiceChannelSelected", Long::class.javaPrimitiveType),
            Hook { call -> if (call.args[0] as Long > 0L) syncIn(0L) },
        )
        listen()
        syncIn(STARTUP_WAIT)
    }

    fun stop() {
        running = false
        if (current === this) current = null
        Utils.mainThread.removeCallbacks(syncSoon)
    }

    /** The option was turned on or off. */
    fun optionChanged() = syncIn(0L)

    private fun isOn() = running && settings.getBool(SYNC.key, SYNC.default)

    private fun syncIn(delay: Long) {
        if (!isOn()) return
        Utils.mainThread.removeCallbacks(syncSoon)
        Utils.mainThread.postDelayed(syncSoon, delay)
    }

    /** Background thread. Tried again a few times: at startup Discord may not have logged in yet. */
    private fun sync(attempt: Int) {
        if (!isOn()) return
        try {
            syncNow()
        } catch (e: Throwable) {
            logger.warn("Couldn't sync the people you muted (try ${attempt + 1}): $e")
            if (attempt + 1 < TRIES) {
                Utils.mainThread.postDelayed({ Utils.threadPool.execute { sync(attempt + 1) } }, (attempt + 1) * 5_000L)
            }
        }
    }

    @Synchronized
    private fun syncNow() {
        val me = myId() ?: throw IllegalStateException("Not logged in yet")
        val here = mutedHere()
        val saved = settings.getString(LAST_SYNC, "")
        val last = lastSync(saved, me)
        var account = SavedMutes.read(sectionOf(PreloadedSettings.get()))
        val changes = HashMap<Long, Boolean>()
        // Null: the phone's mutes are from another account, so none are this one's to send.
        if (last != null) {
            for (id in SavedMutes.difference(here, last)) if ((id in here) != (id in account)) changes[id] = id in here
        }
        if (changes.isNotEmpty()) {
            val kept = PreloadedSettings.update { root ->
                ProtoMessage.nested(SECTION, SavedMutes.with(sectionOf(root), changes, System.currentTimeMillis()).toBytes())
            }
            account = SavedMutes.read(sectionOf(kept))
        }
        apply(me, account, here)
    }

    /** Another device changed the [account]'s mutes. What was changed here and isn't saved yet is left alone. */
    @Synchronized
    private fun received(account: Set<Long>) {
        if (!isOn()) return
        val me = myId() ?: return
        val last = lastSync(settings.getString(LAST_SYNC, ""), me)
        if (account == last) return
        val here = mutedHere()
        if (here == last) apply(me, account, here) else syncIn(0L)
    }

    /** Makes the phone's mutes the [account]'s, except for those changed since they were [seen]: their own sync follows. */
    private fun apply(me: Long, account: Set<Long>, seen: Set<Long>) {
        val store = StoreStream.getMediaSettings()
        val now = mutedHere()
        applying = Thread.currentThread()
        try {
            for (id in SavedMutes.difference(now, account)) if ((id in now) == (id in seen)) store.toggleUserMuted(id)
        } finally {
            applying = null
        }
        // Last: if the app closes halfway, the rest isn't taken for changes made here.
        settings.setString(LAST_SYNC, "$me:" + account.joinToString(","))
    }

    /** Who was muted after the last sync: nobody before the first one, and null if it was for another account. */
    private fun lastSync(saved: String, me: Long): Set<Long>? {
        if (saved.isEmpty()) return emptySet()
        val colon = saved.indexOf(':')
        if (saved.substring(0, colon) != me.toString()) return null
        val ids = HashSet<Long>()
        for (id in saved.substring(colon + 1).split(',')) id.toLongOrNull()?.let { ids.add(it) }
        return ids
    }

    private fun mutedHere(): Set<Long> {
        val muted = HashSet<Long>()
        for ((id, isMuted) in StoreStream.getMediaSettings().mutedUsers) if (isMuted) muted.add(id)
        return muted
    }

    private fun myId(): Long? = StoreStream.getUsers().me?.id?.takeIf { it > 0L }

    private class Payload(
        @SerializedName("type") val type: Int = 0,
        @SerializedName("proto") val proto: String? = null,
    )

    private class SettingsUpdate(
        @SerializedName("settings") val settings: Payload? = null,
        @SerializedName("partial") val partial: Boolean = false,
    )

    companion object {
        val SYNC = FixOption(
            "voiceSyncMutes",
            "Sync who you mute",
            "People you mute for yourself in a call are muted on your other devices too, and the other way around. The " +
                "first time, the mutes of both are kept.",
            false,
        )

        /** Whose mutes were synced last and who was muted then: "account id:user id,user id". */
        private const val LAST_SYNC = "voiceMutesSynced"
        private const val SECTION = 16
        private const val PRELOADED = 1
        private const val TRIES = 4
        private const val STARTUP_WAIT = 6_000L

        @Volatile private var current: MuteSync? = null
        private var listening = false

        private fun sectionOf(root: ProtoMessage) = root.child(SECTION) ?: ProtoMessage.EMPTY

        /** Aliucord has no way to stop listening, so it's done once and passed on to the fix that's running. */
        private fun listen() {
            if (listening) return
            listening = true
            GatewayAPI.onEvent("USER_SETTINGS_PROTO_UPDATE", SettingsUpdate::class.java) { update ->
                val sync = current?.takeIf { it.isOn() } ?: return@onEvent
                val payload = update.settings ?: return@onEvent
                val proto = payload.proto
                if (payload.type != PRELOADED || proto == null) return@onEvent
                Utils.threadPool.execute {
                    try {
                        // A partial update only has the sections that changed.
                        val section = ProtoMessage.read(Base64.decode(proto, Base64.DEFAULT)).child(SECTION)
                        if (section != null || !update.partial) sync.received(SavedMutes.read(section ?: ProtoMessage.EMPTY))
                    } catch (e: Throwable) {
                        sync.logger.warn("Couldn't read a settings update: $e")
                    }
                }
            }
        }
    }
}
