package com.github.yutaplug.fixes.settings

import android.util.Base64
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.InsteadHook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.IOUtils
import com.aliucord.utils.ReflectUtils
import com.discord.app.AppActivity
import com.discord.models.domain.ModelUserSettings
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserSettings
import com.discord.widgets.settings.WidgetSettingsPrivacy
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.ProtoMessage
import org.json.JSONObject
import rx.subjects.SerializedSubject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * "Who can send you a friend request" in Privacy & Safety. Discord 126.21 reads and saves it through its old
 * settings API, which doesn't have it anymore, so the switches showed the wrong thing and changes were lost.
 * It's read from and saved to the account's current settings (`/users/@me/settings-proto/1`, privacy →
 * friend_source_flags) instead, and handed to Discord's own screen, which draws the switches from it as usual.
 *
 * Flags: 2 = friends of friends, 4 = server members, 8 = everyone (14 = all three).
 */
internal class FriendRequestPrivacy(private val patcher: FixPatcher, private val logger: Logger) {
    /** The account the values below belong to. */
    @Volatile private var accountId = 0L

    /** What the account has, once read. */
    @Volatile private var saved: Int? = null

    /** What you picked and isn't saved yet. */
    @Volatile private var picked: Int? = null

    private var worker: ScheduledExecutorService? = null
    private var pendingSave: ScheduledFuture<*>? = null
    private var loading = false

    fun start() {
        worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "Fixes-FriendRequests") }
        patcher.patch(
            StoreUserSettings::class.java.getDeclaredMethod(
                "setFriendSourceFlags",
                AppActivity::class.java,
                java.lang.Boolean::class.java,
                java.lang.Boolean::class.java,
                java.lang.Boolean::class.java,
            ),
            InsteadHook { call ->
                if (call.args[0] == null) return@InsteadHook null
                val everyone = call.args[1] as Boolean? ?: false
                val serverMembers = call.args[2] as Boolean? ?: false
                val friendsOfFriends = call.args[3] as Boolean? ?: false
                pick(if (everyone) ALL else (if (serverMembers) SERVER_MEMBERS else 0) or (if (friendsOfFriends) FRIENDS_OF_FRIENDS else 0))
                null
            },
        )
        // Discord fills the switches from the old API's settings; they get the real value instead.
        patcher.patch(
            ModelUserSettings::class.java.getDeclaredMethod("getFriendSourceFlags"),
            PreHook { call -> shown()?.let { call.result = model(it) } },
        )
        patcher.patch(
            WidgetSettingsPrivacy::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { load() },
        )
    }

    fun stop() {
        worker?.shutdownNow()
        worker = null
        pendingSave = null
        loading = false
        picked = null
    }

    /** The value the switches should show: what you picked, or what the account has. */
    private fun shown(): Int? {
        if (accountId != myId()) return null
        return picked ?: saved
    }

    private fun pick(flags: Int) {
        if (accountId != myId()) {
            accountId = myId()
            saved = null
        }
        picked = flags
        publish(flags)
        val worker = worker ?: return
        synchronized(this) {
            pendingSave?.cancel(false)
            // A moment later, so tapping several switches in a row saves once.
            pendingSave = worker.schedule({ save() }, SAVE_DELAY_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun load() {
        val worker = worker ?: return
        synchronized(this) {
            if (loading) return
            loading = true
        }
        worker.execute {
            try {
                val account = myId()
                val flags = flagsOf(request("GET", null))
                accountId = account
                saved = flags
                if (picked == null) publish(flags)
            } catch (e: Throwable) {
                logger.warn("Could not read who can send you friend requests", e)
            } finally {
                synchronized(this) { loading = false }
            }
        }
    }

    private fun save() {
        val flags = picked ?: return
        try {
            var settings = request("GET", null)
            var attempt = 0
            while (true) {
                val body = JSONObject()
                    .put("settings", Base64.encodeToString(privacyWith(settings, flags), Base64.NO_WRAP))
                    .put("required_data_version", ProtoMessage.read(settings).child(1)?.number(3) ?: 0L)
                val response = requestJson("PATCH", body)
                settings = Base64.decode(response.getString("settings"), Base64.DEFAULT)
                // Changed on another device meanwhile: try again on top of that, once.
                if (!response.optBoolean("out_of_date") || attempt++ > 0) break
                settings = request("GET", null)
            }
            saved = flagsOf(settings)
            if (saved != flags) throw IllegalStateException("Discord kept a different choice")
        } catch (e: Throwable) {
            logger.warn("Could not save who can send you friend requests", e)
            Utils.mainThread.post { Utils.showToast("Could not save who can send you friend requests: ${e.message}", true) }
        } finally {
            if (picked == flags) {
                picked = null
                saved?.let { publish(it) }
            }
        }
    }

    /** The settings change that sets [flags]: the whole privacy section (Discord replaces sections it's sent). */
    private fun privacyWith(settings: ByteArray, flags: Int): ByteArray {
        val empty = ProtoMessage.EMPTY
        val privacy = ProtoMessage.read(settings).child(PRIVACY) ?: empty
        val wrapper = (privacy.child(FRIEND_SOURCE_FLAGS) ?: empty).replacing(1, ProtoMessage.varint(1, flags.toLong()))
        val updated = privacy.replacing(FRIEND_SOURCE_FLAGS, ProtoMessage.nested(FRIEND_SOURCE_FLAGS, wrapper.toBytes()))
        return ProtoMessage.nested(PRIVACY, updated.toBytes())
    }

    private fun flagsOf(settings: ByteArray): Int {
        // No value means Discord's default, everyone; an empty one means no one (0 isn't written out).
        val wrapper = ProtoMessage.read(settings).child(PRIVACY)?.child(FRIEND_SOURCE_FLAGS) ?: return ALL
        return (wrapper.number(1) ?: 0L).toInt() and ALL
    }

    /** Hands [flags] to Discord's own store, which the Privacy & Safety screen draws its switches from. */
    private fun publish(flags: Int) {
        val holder = ReflectUtils.getField(StoreStream.getUserSettings(), FLAGS_SUBJECT)
        @Suppress("UNCHECKED_CAST")
        (holder as SerializedSubject<ModelUserSettings.FriendSourceFlags, ModelUserSettings.FriendSourceFlags>).onNext(model(flags))
    }

    private fun model(flags: Int) = ModelUserSettings.FriendSourceFlags().apply {
        ReflectUtils.setField(this, "all", flags and EVERYONE != 0)
        ReflectUtils.setField(this, "mutualGuilds", flags and SERVER_MEMBERS != 0)
        ReflectUtils.setField(this, "mutualFriends", flags and FRIENDS_OF_FRIENDS != 0)
    }

    private fun myId(): Long = StoreStream.getUsers().me?.id ?: 0L

    private fun request(method: String, body: JSONObject?): ByteArray =
        Base64.decode(requestJson(method, body).getString("settings"), Base64.DEFAULT)

    private fun requestJson(method: String, body: JSONObject?): JSONObject {
        val request = Http.Request.newDiscordRNRequest(ROUTE, method)
        try {
            request.setRequestTimeout(15_000)
            request.setHeader("Content-Type", "application/json")
            if (body == null) request.execute() else request.executeWithBody(body.toString())
            val status = request.conn.responseCode
            val stream = if (status / 100 == 2) request.conn.inputStream else request.conn.errorStream
            val text = stream?.let { IOUtils.readAsText(it) } ?: ""
            if (status / 100 != 2) {
                val message = try {
                    JSONObject(text).optString("message")
                } catch (_: Exception) {
                    ""
                }
                throw IllegalStateException(if (message.isNotEmpty()) message else "Discord answered $status")
            }
            return JSONObject(text)
        } finally {
            request.close()
        }
    }

    private companion object {
        const val FLAGS_SUBJECT = "friendSourceFlagsSubject"
        const val ROUTE = "/users/@me/settings-proto/1"
        const val PRIVACY = 8
        const val FRIEND_SOURCE_FLAGS = 11
        const val FRIENDS_OF_FRIENDS = 2
        const val SERVER_MEMBERS = 4
        const val EVERYONE = 8
        const val ALL = 14
        const val SAVE_DELAY_MS = 500L
    }
}
