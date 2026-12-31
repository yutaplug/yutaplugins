package com.github.yutaplug.fixes.profilestyles

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.github.yutaplug.fixes.datasaver.DataSaver
import com.github.yutaplug.fixes.fakenitro.HiddenColors
import com.github.yutaplug.fixes.fakenitro.ProfileSources
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A profile's looks that 126.21 drops: its two profile colors and the SKUs of its equipped effect and frame.
 * [hiddenColors] are the ones hidden in its bio, shown when it has no real ones.
 */
internal class ProfileLook(val themeColors: IntArray?, val hiddenColors: IntArray?, val effectSku: Long, val frameSku: Long) {
    fun over(base: ProfileLook?) = if (base == null) {
        this
    } else {
        ProfileLook(
            themeColors ?: base.themeColors,
            hiddenColors ?: base.hiddenColors,
            if (effectSku != 0L) effectSku else base.effectSku,
            if (frameSku != 0L) frameSku else base.frameSku,
        )
    }
}

/**
 * Profile looks from each profile response (`user_profile`, and `guild_member_profile` for a server profile; field
 * names from docs.discord.food and Discord's client). A server profile's own looks win over the account's.
 */
internal object ProfileLooks {
    private val logger = Logger("Fixes/ProfileLooks")

    /** By "user:guild" (guild 0 for the account's own profile), the most recently opened kept. */
    private val looks: MutableMap<String, ProfileLook> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ProfileLook>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ProfileLook>?) = size > 300
        },
    )

    /** Whether colors hidden in a bio count for profiles without real ones. Set by the Fake profile colors fix. */
    @Volatile var hiddenColors = false

    /** Whether profiles are shown in their colors. Set by the Profile effects fix. */
    var paintsColors = false

    /** Told on the main thread with a user id whose looks just arrived. */
    val listeners = CopyOnWriteArrayList<(Long) -> Unit>()

    fun get(userId: Long, guildId: Long): ProfileLook? {
        val own = looks["$userId:0"]
        if (guildId == 0L) return own
        return looks["$userId:$guildId"]?.over(own) ?: own
    }

    /** Reads a profile response's text (on Retrofit's thread). */
    fun take(text: String) {
        val userId = try {
            val json = JSONObject(text)
            val user = json.optJSONObject("user") ?: return
            val userId = user.optString("id").toLongOrNull() ?: return
            val styled = NameLooks.takeProfile(userId, user)
            val own = read(json.optJSONObject("user_profile"))
            looks["$userId:0"] = own
            var server: ProfileLook? = null
            var styledThere = "none"
            json.optJSONObject("guild_member_profile")?.let { profile ->
                val guildId = profile.optString("guild_id").toLongOrNull()
                if (guildId != null) {
                    server = read(profile)
                    looks["$userId:$guildId"] = server!!
                    styledThere = NameLooks.takeMember(userId, guildId, json.optJSONObject("guild_member"))
                }
            }
            // One line per opened profile, so a log shows whether looks arrived when someone reports them missing.
            logger.verbose("Profile looks: account ${describe(own)}, server ${server?.let { describe(it) } ?: "none"}, name style $styled, in the server $styledThere")
            userId
        } catch (e: Exception) {
            logger.error("Couldn't read a profile's looks", e)
            return
        }
        Utils.mainThread.post {
            tell(userId)
            ProfileSources.arrived(userId)
        }
    }

    /** Has the open profiles of [userId] show their looks again (main thread). */
    fun tell(userId: Long) {
        for (listener in listeners) listener(userId)
    }

    /** Your account's profile has another effect and frame now (0 for none). Only matters once it was opened. */
    fun wear(userId: Long, effectSku: Long, frameSku: Long) {
        val before = looks["$userId:0"] ?: return
        looks["$userId:0"] = ProfileLook(before.themeColors, before.hiddenColors, effectSku, frameSku)
        Utils.mainThread.post { tell(userId) }
    }

    private fun describe(look: ProfileLook) =
        "colors ${look.themeColors != null}, hidden colors ${look.hiddenColors != null}, effect ${look.effectSku != 0L}, frame ${look.frameSku != 0L}"

    private fun read(profile: JSONObject?): ProfileLook {
        if (profile == null) return ProfileLook(null, null, 0, 0)
        val theme = profile.optJSONArray("theme_colors")?.let { list ->
            if (list.length() < 2 || list.isNull(0) || list.isNull(1)) null
            else intArrayOf(list.optInt(0) or OPAQUE, list.optInt(1) or OPAQUE)
        }
        val hidden = if (hiddenColors && !profile.isNull("bio")) {
            HiddenColors.read(profile.optString("bio"))?.let { intArrayOf(it[0] or OPAQUE, it[1] or OPAQUE) }
        } else {
            null
        }
        var effect = 0L
        var frame = 0L
        val owned = profile.optJSONArray("collectibles") ?: JSONArray()
        var index = 0
        while (index < owned.length()) {
            val item = owned.optJSONObject(index++) ?: continue
            val sku = item.optString("sku_id").toLongOrNull() ?: continue
            when (item.optInt("type", -1)) {
                TYPE_EFFECT -> effect = sku
                TYPE_FRAME -> frame = sku
            }
        }
        if (effect == 0L) effect = profile.optJSONObject("profile_effect")?.optString("id")?.toLongOrNull() ?: 0L
        return ProfileLook(theme, hidden, effect, frame)
    }

    fun clear() {
        looks.clear()
        listeners.clear()
    }

    const val TYPE_EFFECT = 1
    const val TYPE_FRAME = 3
    private const val OPAQUE = -0x1000000
}

/**
 * The collectibles' details (`GET /collectibles-products/{sku}`: the product's `items`), by SKU and item type.
 * Callbacks run on the main thread, with null when the item can't be had.
 */
internal object CollectibleItems {
    private val logger = Logger("Fixes/CollectibleItems")
    private val items: MutableMap<String, JSONObject> = Collections.synchronizedMap(
        object : LinkedHashMap<String, JSONObject>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, JSONObject>?) = size > 40
        },
    )
    private val waiting = HashMap<String, MutableList<(JSONObject?) -> Unit>>()

    fun get(sku: Long, type: Int, then: (JSONObject?) -> Unit) {
        val key = "$sku:$type"
        items[key]?.let { return then(it) }
        synchronized(waiting) {
            val queue = waiting[key]
            if (queue != null) {
                queue.add(then)
                return
            }
            waiting[key] = mutableListOf(then)
        }
        Utils.threadPool.execute {
            val item = try {
                fetch(sku, type)
            } catch (e: Throwable) {
                logger.warn("Couldn't load collectible $sku: ${e.message}")
                null
            }
            if (item != null) items[key] = item
            val callbacks = synchronized(waiting) { waiting.remove(key) } ?: return@execute
            Utils.mainThread.post { for (callback in callbacks) callback(item) }
        }
    }

    private fun fetch(sku: Long, type: Int): JSONObject? {
        val request = Http.Request.newDiscordRNRequest("/collectibles-products/$sku")
        try {
            request.setRequestTimeout(15_000)
            val response = request.execute()
            if (!response.ok()) return null
            val product = JSONObject(response.text())
            val list = product.optJSONArray("items") ?: return null
            var index = 0
            while (index < list.length()) {
                val item = list.optJSONObject(index++) ?: continue
                if (item.optInt("type", -1) == type) return item
            }
            return null
        } finally {
            request.close()
        }
    }

    fun clear() = items.clear()
}

/** Image files (effects and frame layers) kept on disk, the newest [MAX_FILES] at most. */
internal object AssetFiles {
    private val logger = Logger("Fixes/AssetFiles")
    private const val MAX_FILES = 80

    /** The file for [url], downloaded if needed. Background threads only; null when it can't be had. */
    fun get(url: String): File? {
        val dir = File(Utils.appContext.cacheDir, "fixes_profile_assets").apply { mkdirs() }
        val file = File(dir, name(url))
        if (file.exists() && file.length() > 0) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        if (DataSaver.holds(url)) return null
        return try {
            val part = File(dir, file.name + ".part")
            Http.simpleDownload(url, part)
            if (!part.renameTo(file)) return null
            trim(dir)
            file
        } catch (e: Throwable) {
            logger.warn("Couldn't download $url: ${e.message}")
            null
        }
    }

    private fun trim(dir: File) {
        val files = dir.listFiles() ?: return
        if (files.size <= MAX_FILES) return
        files.sortBy { it.lastModified() }
        var extra = files.size - MAX_FILES
        var index = 0
        while (extra > 0 && index < files.size) {
            if (files[index++].delete()) extra--
        }
    }

    private fun name(url: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
        val out = StringBuilder()
        for (byte in digest) out.append(String.format("%02x", byte))
        return out.toString()
    }
}
