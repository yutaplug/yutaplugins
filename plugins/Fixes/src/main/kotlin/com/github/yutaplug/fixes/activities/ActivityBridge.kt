package com.github.yutaplug.fixes.activities

import android.content.Intent
import android.net.Uri
import android.webkit.JavascriptInterface
import androidx.fragment.app.FragmentActivity
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.wrappers.ChannelWrapper
import com.discord.models.user.User
import com.discord.stores.StoreStream
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** What the bridge needs from the window it runs in. */
internal interface ActivityHost {
    /** Posts [message] (a JSON array) to the activity's frame. Any thread. */
    fun post(message: String)

    /** The activity asked to be closed. */
    fun closeFromActivity()

    /** 1 unlocked, 2 portrait, 3 landscape. */
    fun lockOrientation(state: Int)

    fun screen(): FragmentActivity?

    /** 0 focused (full size), 1 minimized. */
    fun layoutMode(): Int
}

/**
 * The Discord side of the Embedded App SDK's messages (github.com/discord/embedded-app-sdk), which the activity sends
 * to its parent page and the page hands to [receive]. Every message is `[opcode, payload]`: 0 handshake, 1 frame (a
 * command, with a nonce the answer repeats), 2 close. After the handshake Discord sends READY; answers are frames with
 * `evt: null`, errors frames with `evt: "ERROR"` and `{code, message}`, events frames with `cmd: "DISPATCH"`.
 */
internal class ActivityBridge(
    private val host: ActivityHost,
    private val app: ActivityApp,
    @Volatile var instance: ActivityInstance,
) {
    private val logger = Logger("Fixes/Activities")
    private val subscribed = HashSet<String>()

    @Volatile private var ready = false

    @JavascriptInterface
    fun receive(raw: String) {
        try {
            val message = JSONArray(raw)
            val payload = message.optJSONObject(1) ?: return
            when (message.optInt(0, -1)) {
                OP_HANDSHAKE -> handshake(payload)
                OP_FRAME -> Utils.threadPool.execute { command(payload) }
                OP_CLOSE -> {
                    logger.info("${app.name} closed itself: ${payload.optInt("code")} ${payload.optString("message")}")
                    Utils.mainThread.post { host.closeFromActivity() }
                }
            }
        } catch (e: Throwable) {
            logger.error("Couldn't read a message from ${app.name}", e)
        }
    }

    // region events

    /** Tells the activity it's now shown full size or minimized, if it asked to know. */
    fun layoutChanged() = dispatchIfSubscribed("ACTIVITY_LAYOUT_MODE_UPDATE", JSONObject().put("layout_mode", host.layoutMode()))

    /** Tells the activity who is playing now, if it asked to know. */
    fun participantsChanged(now: ActivityInstance) {
        instance = now
        dispatchIfSubscribed("ACTIVITY_INSTANCE_PARTICIPANTS_UPDATE", JSONObject().put("participants", participants()))
    }

    private fun dispatchIfSubscribed(event: String, data: JSONObject) {
        if (!ready) return
        if (synchronized(subscribed) { subscribed.contains(event) }) dispatch(event, data)
    }

    private fun dispatch(event: String, data: JSONObject) {
        host.post(JSONArray().put(OP_FRAME).put(JSONObject().put("cmd", "DISPATCH").put("evt", event).put("data", data).put("nonce", JSONObject.NULL)).toString())
    }

    // endregion

    private fun handshake(payload: JSONObject) {
        val clientId = payload.optString("client_id")
        if (clientId.isNotEmpty() && clientId != app.id.toString()) {
            logger.warn("Handshake from client $clientId in ${app.name} (${app.id})")
            host.post(JSONArray().put(OP_CLOSE).put(JSONObject().put("code", CLOSE_INVALID_CLIENT).put("message", "Invalid client id")).toString())
            return
        }
        ready = true
        val config = JSONObject()
            .put("cdn_host", "cdn.discordapp.com")
            .put("api_endpoint", "//discord.com/api")
            .put("environment", "production")
        val data = JSONObject().put("v", 1).put("config", config)
        me()?.let { data.put("user", user(it)) }
        dispatch("READY", data)
    }

    private fun command(frame: JSONObject) {
        val cmd = frame.optString("cmd")
        val nonce = frame.optString("nonce")
        val args = frame.optJSONObject("args") ?: JSONObject()
        try {
            when (cmd) {
                "SUBSCRIBE" -> subscribe(cmd, nonce, frame.optString("evt"), true)
                "UNSUBSCRIBE" -> subscribe(cmd, nonce, frame.optString("evt"), false)
                "AUTHORIZE" -> authorize(cmd, nonce, args)
                "AUTHENTICATE" -> authenticate(cmd, nonce, args)
                "GET_INSTANCE_CONNECTED_PARTICIPANTS", "GET_ACTIVITY_INSTANCE_CONNECTED_PARTICIPANTS" ->
                    answer(cmd, nonce, JSONObject().put("participants", participants()))
                "GET_CURRENT_USER" -> answer(cmd, nonce, me()?.let { user(it) })
                "GET_USER" -> answer(cmd, nonce, args.optString("id").toLongOrNull()?.let { StoreStream.getUsers().users[it] }?.let { user(it) })
                "GET_CURRENT_USER_GUILD_MEMBER" -> answer(cmd, nonce, member(args.optString("guild_id").toLongOrNull(), me()?.id))
                "GET_GUILD_MEMBER" -> answer(cmd, nonce, member(args.optString("guild_id").toLongOrNull(), args.optString("user_id").toLongOrNull()))
                "GET_CHANNEL" -> channel(cmd, nonce, args.optString("channel_id").toLongOrNull())
                "GET_PLATFORM_BEHAVIORS" -> answer(cmd, nonce, JSONObject().put("iosKeyboardResizesView", false))
                "USER_SETTINGS_GET_LOCALE" -> answer(cmd, nonce, JSONObject().put("locale", Locale.getDefault().toLanguageTag()))
                "ENCOURAGE_HW_ACCELERATION" -> answer(cmd, nonce, JSONObject().put("enabled", true))
                // The activity's console and analytics: nothing to keep, but answered so it carries on.
                "CAPTURE_LOG", "SEND_ANALYTICS_EVENT" -> answer(cmd, nonce, null)
                "SET_ACTIVITY" -> {
                    // Shown nowhere on this client; given back as set, which is what the activity expects.
                    val activity = args.optJSONObject("activity") ?: JSONObject()
                    if (!activity.has("name")) activity.put("name", app.name)
                    if (!activity.has("type")) activity.put("type", 0)
                    answer(cmd, nonce, activity)
                }
                "SET_CONFIG" -> answer(cmd, nonce, JSONObject().put("use_interactive_pip", args.optBoolean("use_interactive_pip")))
                "SET_ORIENTATION_LOCK_STATE" -> {
                    val state = args.optInt("lock_state", 1)
                    Utils.mainThread.post { host.lockOrientation(state) }
                    answer(cmd, nonce, null)
                }
                "OPEN_EXTERNAL_LINK" -> openLink(cmd, nonce, args.optString("url"))
                "INITIATE_IMAGE_UPLOAD" -> uploadImage(cmd, nonce)
                "GET_SKUS_EMBEDDED" -> answer(cmd, nonce, JSONObject().put("skus", JSONArray()))
                "GET_ENTITLEMENTS_EMBEDDED" -> answer(cmd, nonce, JSONObject().put("entitlements", JSONArray()))
                "SHARE_LINK" -> answer(cmd, nonce, JSONObject().put("success", false).put("didCopyLink", false).put("didSendMessage", false))
                "OPEN_INVITE_DIALOG", "OPEN_SHARE_MOMENT_DIALOG" -> answer(cmd, nonce, null)
                else -> {
                    logger.info("${app.name} asked for $cmd, which isn't supported")
                    fail(cmd, nonce, ERROR_INVALID_COMMAND, "$cmd isn't supported on this client")
                }
            }
        } catch (e: Throwable) {
            logger.error("$cmd from ${app.name} failed", e)
            fail(cmd, nonce, ERROR_INVALID_PAYLOAD, e.message ?: "Failed")
        }
    }

    private fun subscribe(cmd: String, nonce: String, event: String, on: Boolean) {
        synchronized(subscribed) { if (on) subscribed.add(event) else subscribed.remove(event) }
        answer(cmd, nonce, JSONObject().put("evt", event))
        if (!on) return
        // The current state right away, as newer Discord does.
        when (event) {
            "ACTIVITY_LAYOUT_MODE_UPDATE" -> layoutChanged()
            "ACTIVITY_INSTANCE_PARTICIPANTS_UPDATE" -> participantsChanged(instance)
            "CURRENT_USER_UPDATE" -> me()?.let { dispatch(event, user(it)) }
            "THERMAL_STATE_UPDATE" -> dispatch(event, JSONObject().put("thermal_state", 0))
        }
    }

    // region OAuth2

    /**
     * Asks you whether the app may have what it asks for (unless it already has it), then authorizes it and gives the
     * activity the code, which it trades for a token on its own server.
     */
    private fun authorize(cmd: String, nonce: String, args: JSONObject) {
        val clientId = args.optString("client_id").ifEmpty { app.id.toString() }
        val scopes = ArrayList<String>()
        val scopeList = args.optJSONArray("scope")
        if (scopeList != null) {
            var i = 0
            while (i < scopeList.length()) scopes.add(scopeList.optString(i++))
        } else {
            for (scope in args.optString("scope").split(' ')) if (scope.isNotEmpty()) scopes.add(scope)
        }
        val query = StringBuilder("client_id=").append(Uri.encode(clientId))
            .append("&response_type=").append(Uri.encode(args.optString("response_type").ifEmpty { "code" }))
            .append("&scope=").append(Uri.encode(scopes.joinToString(" ")))
            // Activities are authorized to your account (a user install), for the check and the authorization alike.
            .append("&integration_type=1")
        for (key in listOf("state", "code_challenge", "code_challenge_method", "nonce")) {
            val value = args.optString(key)
            if (value.isNotEmpty()) query.append('&').append(key).append('=').append(Uri.encode(value))
        }
        logger.info("${app.name} asks to authorize: scopes $scopes, prompt \"${args.optString("prompt")}\"")
        val info = try {
            ActivityApi.authorizeInfo(query.toString())
        } catch (e: Throwable) {
            logger.warn("Couldn't check ${app.name}'s authorization: ${e.message}")
            fail(cmd, nonce, ERROR_OAUTH, e.message ?: "Couldn't authorize")
            return
        }
        // `prompt: none` (which the SDK's own example uses) only skips the question when the app already has what it
        // asks for; otherwise newer Discord still asks.
        if (info.optBoolean("authorized")) {
            logger.info("${app.name} is already authorized")
            finishAuthorize(cmd, nonce, query.toString())
            return
        }
        val name = info.optJSONObject("application")?.optString("name")?.ifEmpty { null } ?: app.name
        Utils.mainThread.post { askToAuthorize(cmd, nonce, name, scopes, query.toString()) }
    }

    private fun askToAuthorize(cmd: String, nonce: String, name: String, scopes: List<String>, query: String) {
        val screen = host.screen()
        if (screen == null) {
            fail(cmd, nonce, ERROR_OAUTH, "Couldn't ask")
            return
        }
        // A plain ConfirmDialog: Android refuses to add an anonymous subclass of a fragment, and Discord's show()
        // swallows that, so the question never appeared and the activity waited forever. Only its buttons close it,
        // so every answer reaches the activity.
        val dialog = ConfirmDialog()
        dialog.isCancelable = false
        val wants = scopes.mapNotNull { SCOPE_TEXT[it] }.distinct()
        dialog.setTitle("Authorize $name?")
            .setDescription(
                "$name wants to:\n" + (if (wants.isEmpty()) "• Know who you are" else wants.joinToString("\n") { "• $it" }) +
                    "\n\nIt can't read your messages or act as you.",
            )
            .setOnOkListener {
                dialog.dismiss()
                Utils.threadPool.execute { finishAuthorize(cmd, nonce, query) }
            }
            .setOnCancelListener {
                dialog.dismiss()
                fail(cmd, nonce, ERROR_OAUTH, "Authorization was cancelled")
            }
            .show(screen.supportFragmentManager, "FixesActivityAuthorize")
        logger.info("Asked whether to authorize $name")
    }

    private fun finishAuthorize(cmd: String, nonce: String, query: String) {
        try {
            answer(cmd, nonce, JSONObject().put("code", ActivityApi.authorize(query)))
            logger.info("Authorized ${app.name}")
        } catch (e: Throwable) {
            logger.warn("Couldn't authorize ${app.name}: ${e.message}")
            fail(cmd, nonce, ERROR_OAUTH, e.message ?: "Couldn't authorize")
        }
    }

    /** Checks the token the activity got with Discord, and tells it whose it is. */
    private fun authenticate(cmd: String, nonce: String, args: JSONObject) {
        val token = args.optString("access_token")
        if (token.isEmpty()) {
            fail(cmd, nonce, ERROR_INVALID_TOKEN, "No access token")
            return
        }
        val info = try {
            ActivityApi.tokenInfo(token)
        } catch (e: Throwable) {
            fail(cmd, nonce, ERROR_INVALID_TOKEN, e.message ?: "Invalid token")
            return
        }
        val user = info.optJSONObject("user") ?: me()?.let { user(it) } ?: JSONObject()
        if (!user.has("public_flags")) user.put("public_flags", 0)
        if (!user.has("discriminator")) user.put("discriminator", "0")
        val application = info.optJSONObject("application") ?: JSONObject().put("id", app.id.toString()).put("name", app.name)
        if (!application.has("description")) application.put("description", "")
        answer(
            cmd,
            nonce,
            JSONObject()
                .put("access_token", token)
                .put("user", user)
                .put("scopes", info.optJSONArray("scopes") ?: JSONArray())
                .put("expires", info.optString("expires"))
                .put("application", application),
        )
    }

    // endregion

    private fun openLink(cmd: String, nonce: String, url: String) {
        val uri = Uri.parse(url)
        if (uri.scheme != "https" && uri.scheme != "http") {
            answer(cmd, nonce, JSONObject().put("opened", false))
            return
        }
        Utils.mainThread.post {
            val opened = try {
                (host.screen() ?: Utils.appActivity).startActivity(Intent(Intent.ACTION_VIEW, uri))
                true
            } catch (_: Throwable) {
                false
            }
            answer(cmd, nonce, JSONObject().put("opened", opened))
        }
    }

    /**
     * INITIATE_IMAGE_UPLOAD (like adding a picture in Whiteboard): the picker, then the image uploaded to Discord for
     * the app, answered with its address.
     */
    private fun uploadImage(cmd: String, nonce: String) {
        Utils.mainThread.post {
            val screen = host.screen()
            if (screen == null) {
                fail(cmd, nonce, ERROR_INVALID_PAYLOAD, "No screen to pick an image on")
                return@post
            }
            ActivityFiles.pick(screen, "image/*") { picked ->
                if (picked == null) {
                    fail(cmd, nonce, ERROR_INVALID_PAYLOAD, "No image was picked")
                    return@pick
                }
                val context = screen.applicationContext
                Utils.threadPool.execute {
                    try {
                        val url = ActivityFiles.uploadImage(context, app.id, picked)
                        answer(cmd, nonce, JSONObject().put("image_url", url))
                    } catch (e: Throwable) {
                        logger.error("Couldn't upload an image for ${app.name}", e)
                        Utils.showToast("Couldn't upload the image")
                        fail(cmd, nonce, ERROR_INVALID_PAYLOAD, e.message ?: "Upload failed")
                    }
                }
            }
        }
    }

    private fun channel(cmd: String, nonce: String, channelId: Long?) {
        val channel = channelId?.let { StoreStream.getChannels().getChannel(it) }
        if (channel == null) {
            fail(cmd, nonce, ERROR_INVALID_CHANNEL, "Unknown channel")
            return
        }
        val wrapped = ChannelWrapper(channel)
        val data = JSONObject()
            .put("id", wrapped.id.toString())
            .put("type", wrapped.type)
            .put("name", wrapped.name ?: "")
            .put("voice_states", JSONArray())
            .put("messages", JSONArray())
        if (wrapped.guildId != 0L) data.put("guild_id", wrapped.guildId.toString())
        answer(cmd, nonce, data)
    }

    private fun participants(): JSONArray {
        val users = StoreStream.getUsers().users
        val out = JSONArray()
        for (id in instance.userIds) {
            val user = users[id] ?: continue
            val json = user(user)
            member(instance.guildId, id)?.optString("nick")?.takeIf { it.isNotEmpty() }?.let { json.put("nickname", it) }
            out.put(json)
        }
        return out
    }

    private fun me(): User? = try {
        StoreStream.getUsers().me
    } catch (_: Throwable) {
        null
    }

    /** A user as the SDK reads one. */
    private fun user(user: User): JSONObject {
        val json = JSONObject()
            .put("id", user.id.toString())
            .put("username", user.username)
            .put("discriminator", user.discriminator.toString())
            .put("avatar", user.avatar ?: JSONObject.NULL)
            .put("bot", user.isBot)
            .put("flags", user.flags)
            .put("public_flags", user.publicFlags)
            .put("avatar_decoration_data", AvatarDecorations.json(user))
        // Added by Aliucord's installer, so not in the jar this is built against.
        try {
            (user.javaClass.getMethod("getGlobalName").invoke(user) as String?)?.let { json.put("global_name", it) }
        } catch (_: Throwable) {
        }
        return json
    }

    private fun member(guildId: Long?, userId: Long?): JSONObject? {
        if (guildId == null || userId == null || guildId == 0L) return null
        val member = StoreStream.getGuilds().getMember(guildId, userId) ?: return null
        return JSONObject()
            .put("user_id", userId.toString())
            .put("guild_id", guildId.toString())
            .put("nick", member.nick ?: JSONObject.NULL)
            .put("avatar", member.avatarHash ?: JSONObject.NULL)
            .put("avatar_decoration_data", AvatarDecorations.json(member))
            .put("color_string", JSONObject.NULL)
    }

    private fun answer(cmd: String, nonce: String, data: JSONObject?) {
        host.post(JSONArray().put(OP_FRAME).put(JSONObject().put("cmd", cmd).put("evt", JSONObject.NULL).put("nonce", nonce).put("data", data ?: JSONObject.NULL)).toString())
    }

    private fun fail(cmd: String, nonce: String, code: Int, message: String) {
        val data = JSONObject().put("code", code).put("message", message)
        host.post(JSONArray().put(OP_FRAME).put(JSONObject().put("cmd", cmd).put("evt", "ERROR").put("nonce", if (nonce.isEmpty()) JSONObject.NULL else nonce).put("data", data)).toString())
    }

    private companion object {
        const val OP_HANDSHAKE = 0
        const val OP_FRAME = 1
        const val OP_CLOSE = 2

        const val ERROR_INVALID_PAYLOAD = 4000
        const val ERROR_INVALID_COMMAND = 4002
        const val ERROR_INVALID_CHANNEL = 4005
        const val ERROR_INVALID_TOKEN = 4009
        const val ERROR_OAUTH = 5000
        const val CLOSE_INVALID_CLIENT = 4000

        /** What each OAuth2 scope lets the app do, as you'd say it. */
        val SCOPE_TEXT = mapOf(
            "identify" to "Know your username and profile picture",
            "email" to "Know your email address",
            "guilds" to "Know which servers you're in",
            "guilds.members.read" to "Read your server profiles",
            "connections" to "Know your connected accounts",
            "relationships.read" to "Know your friends",
            "rpc.activities.write" to "Set your activity status",
            "activities.write" to "Set your activity status",
            "activities.read" to "Know your activities",
            "applications.commands" to "Use its commands",
            "dm_channels.read" to "Know your direct messages",
        )
    }
}
