package com.github.yutaplug.fixes.notifications

import android.util.Base64
import com.aliucord.Http
import com.aliucord.utils.IOUtils
import com.github.yutaplug.fixes.ProtoMessage
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * An account-wide notification option of newer Discord that 126.21 doesn't show. It lives in the user settings
 * protobuf (`PreloadedUserSettings`), in [section] (`notifications` is 7, `voice_and_video` 5) at [field].
 */
internal sealed class AccountSwitch(val title: String, val description: String?, val section: Int, val field: Int) {
    /** Whether it's on, from its section (null when the section isn't there). */
    abstract fun read(section: ProtoMessage?): Boolean

    /** The whole field that sets it [on]. */
    abstract fun write(on: Boolean): ByteArray

    /** A `BoolValue`: missing means Discord's default, on; there but empty means off. */
    class Toggle(title: String, description: String?, field: Int, section: Int = NOTIFICATIONS) :
        AccountSwitch(title, description, section, field) {
        override fun read(section: ProtoMessage?): Boolean {
            val value = section?.child(field) ?: return true
            return value.number(1) == 1L
        }

        override fun write(on: Boolean) = ProtoMessage.boolWrapper(field, on)
    }

    /** One value of an enum: picking it sets the enum to [value]. It can't be turned off, only another picked. */
    class Pick(title: String, field: Int, val value: Long) : AccountSwitch(title, null, NOTIFICATIONS, field) {
        override fun read(section: ProtoMessage?) = (section?.number(field) ?: 0L) == value

        override fun write(on: Boolean) = ProtoMessage.varint(field, value)
    }

    /** An enum where 2 means off and anything else on. */
    class Status(title: String, description: String?, field: Int) : AccountSwitch(title, description, NOTIFICATIONS, field) {
        override fun read(section: ProtoMessage?) = section?.number(field) != 2L

        override fun write(on: Boolean) = ProtoMessage.varint(field, if (on) 1L else 2L)
    }

    companion object {
        const val NOTIFICATIONS = 7
        const val VOICE_AND_VIDEO = 5

        /** "When your messages get reactions" (`reaction_notifications`, field 7). */
        val REACTIONS = listOf(Pick("All Messages", 7, 0), Pick("Only Direct Messages", 7, 1), Pick("Never", 7, 2))

        val OTHERS = listOf(
            Toggle("Get notifications when your friends stream", null, 7, VOICE_AND_VIDEO),
            Toggle(
                "Friendship Anniversary",
                "Receive a notification when you and a friend reach a friendship anniversary, so you can celebrate together.",
                14,
            ),
            Toggle(
                "Voice Activity Notifications",
                "Receive a notification when your closest friends join voice channels in servers with 200 members or fewer.",
                11,
            ),
            Toggle("Friends Online", "Receive a notification when your friend comes online for more than a few minutes.", 12),
            Status("Status Notifications", "Status updates from people you talk to.", 9),
            Toggle("Friend Gaming Activity", "Receive notifications about your friends' gaming activity.", 21),
            Toggle("Profile Updates", "Receive a notification when a friend updates their profile.", 16),
            Toggle("Upcoming Server Events", "Receive a notification when a server you are in has an upcoming event.", 22),
        )

        /** "What friends are told". */
        val SHARING = listOf(
            Toggle("Share when I come online", "Allow friends to receive a push notification when you come online.", 25),
            Toggle("Share when I update my profile", "Allow friends to receive a push notification when you update your profile.", 24),
        )

        val ALL: List<AccountSwitch> = REACTIONS + OTHERS + SHARING
    }
}

/** Reads and saves the [AccountSwitch]es and the badge options. Network calls: background threads only. */
internal object AccountAlerts {
    private const val SETTINGS = "/users/@me/settings-proto/1"
    private const val NOTIFICATION_SETTINGS = "/users/@me/notification-settings"

    /** Whether each switch is on, in [settings] (the encoded settings protobuf). */
    fun states(settings: ByteArray): Map<AccountSwitch, Boolean> {
        val root = ProtoMessage.read(settings)
        val out = LinkedHashMap<AccountSwitch, Boolean>()
        for (switch in AccountSwitch.ALL) out[switch] = switch.read(root.child(switch.section))
        return out
    }

    /**
     * The change to send for [changes]: only the sections they're in, each whole, since Discord replaces each section
     * it's sent; the fields not changed go back as they were.
     */
    fun change(settings: ByteArray, changes: Map<AccountSwitch, Boolean>): ByteArray {
        val root = ProtoMessage.read(settings)
        val sections = LinkedHashMap<Int, ProtoMessage>()
        for ((switch, on) in changes) {
            val section = sections[switch.section] ?: root.child(switch.section) ?: ProtoMessage.EMPTY
            sections[switch.section] = section.replacing(switch.field, switch.write(on))
        }
        val out = ByteArrayOutputStream()
        for ((number, section) in sections) out.write(ProtoMessage.nested(number, section.toBytes()))
        return out.toByteArray()
    }

    /** `versions.data_version`: Discord refuses a change made on top of an older version. */
    fun version(settings: ByteArray): Long = ProtoMessage.read(settings).child(1)?.number(3) ?: 0L

    fun load(): ByteArray = Base64.decode(call("GET", SETTINGS, null).getString("settings"), Base64.DEFAULT)

    /** Saves [changes] and returns the settings Discord has afterwards. Tries once more if they changed meanwhile. */
    fun save(changes: Map<AccountSwitch, Boolean>): ByteArray {
        var settings = load()
        var tries = 0
        while (tries++ < 2) {
            val body = JSONObject()
                .put("settings", Base64.encodeToString(change(settings, changes), Base64.NO_WRAP))
                .put("required_data_version", version(settings))
            if (call("PATCH", SETTINGS, body).optBoolean("out_of_date")) {
                settings = load()
                continue
            }
            val now = load()
            val states = states(now)
            for ((switch, on) in changes) {
                // Picking a reaction option "off" means nothing; only what was picked counts.
                if (switch is AccountSwitch.Pick && !on) continue
                if (states[switch] != on) throw IllegalStateException("Discord didn't keep the change")
            }
            return now
        }
        throw IllegalStateException("Your settings were changed on another device. Try again.")
    }

    /** The badge options' `flags`, read by changing nothing. */
    fun badgeFlags(): Int = call("PATCH", NOTIFICATION_SETTINGS, JSONObject()).getInt("flags")

    fun saveBadgeFlags(flags: Int): Int = call("PATCH", NOTIFICATION_SETTINGS, JSONObject().put("flags", flags)).getInt("flags")

    private fun call(method: String, route: String, body: JSONObject?): JSONObject {
        // Asked as current Discord asks, so the answer has the current settings.
        val request = Http.Request.newDiscordRNRequest(route, method)
        try {
            request.setRequestTimeout(15_000)
            request.setHeader("Content-Type", "application/json")
            if (body == null) request.execute() else request.executeWithBody(body.toString())
            val status = request.conn.responseCode
            val ok = status / 100 == 2
            val text = (if (ok) request.conn.inputStream else request.conn.errorStream)?.let { IOUtils.readAsText(it) } ?: ""
            if (ok) return JSONObject(text)
            val said = try {
                JSONObject(text).optString("message")
            } catch (_: Exception) {
                ""
            }
            throw IllegalStateException(if (said.isNotEmpty()) said else "Discord answered $status")
        } finally {
            request.close()
        }
    }
}
