package com.github.yutaplug.fixes.accounts

import android.content.Context
import com.aliucord.Http
import com.aliucord.Utils
import com.discord.stores.StoreAuthentication
import com.discord.stores.StoreStream
import org.json.JSONArray
import org.json.JSONObject

/** One account you've logged in to on this device. [token] logs in to it. */
internal class SavedAccount(
    val id: Long,
    val username: String,
    val globalName: String?,
    val avatar: String?,
    val token: String,
) {
    val name: String get() = globalName?.takeIf { it.trim().isNotEmpty() } ?: username

    /** Its avatar, or Discord's default one for it. */
    val avatarUrl: String
        get() = if (avatar != null) {
            "https://cdn.discordapp.com/avatars/$id/$avatar.${if (avatar.startsWith("a_")) "gif" else "png"}?size=128"
        } else {
            "https://cdn.discordapp.com/embed/avatars/${(id shr 22) % 6}.png"
        }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id.toString())
        .put("username", username)
        .put("global_name", globalName ?: JSONObject.NULL)
        .put("avatar", avatar ?: JSONObject.NULL)
        .put("token", token)
}

/**
 * The accounts saved for the account switcher. They hold login tokens, so they're kept in Discord's private app
 * storage (shared preferences only this app can read), not in the Fixes settings file on the shared storage.
 */
internal object SavedAccounts {
    private const val PREFS = "FixesAccountSwitcher"
    private const val KEY = "accounts"

    /** How long a switch waits for Discord to confirm the account is still logged in, before switching anyway. */
    private const val CHECK_TIMEOUT_MS = 3_000

    private val prefs get() = Utils.appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<SavedAccount> = try {
        val list = JSONArray(prefs.getString(KEY, "[]"))
        val out = ArrayList<SavedAccount>()
        var i = 0
        while (i < list.length()) {
            val item = list.optJSONObject(i++) ?: continue
            val id = item.optString("id").toLongOrNull() ?: continue
            val token = item.optString("token").takeIf { it.isNotEmpty() } ?: continue
            out.add(
                SavedAccount(
                    id,
                    item.optString("username"),
                    item.optString("global_name").takeIf { !item.isNull("global_name") },
                    item.optString("avatar").takeIf { !item.isNull("avatar") },
                    token,
                ),
            )
        }
        out
    } catch (_: Throwable) {
        emptyList()
    }

    /**
     * Saves [account], replacing an older save of the same account (keeping its place in the list). A token only
     * ever logs in to one account, so any other account saved with the same token was saved wrong (older versions
     * could pair an account with the next one's token) and is dropped: switching to it would only open this one.
     */
    @Synchronized
    fun save(account: SavedAccount) {
        val list = all().filter { it.id == account.id || it.token != account.token }.toMutableList()
        val at = list.indexOfFirst { it.id == account.id }
        if (at >= 0) list[at] = account else list.add(account)
        write(list)
    }

    @Synchronized
    fun remove(id: Long) {
        write(all().filter { it.id != id })
    }

    @Synchronized
    fun removeToken(token: String) {
        write(all().filter { it.token != token })
    }

    /**
     * Writes the app's login token to storage now. Discord saves it with `apply()`, which writes it in the
     * background, so a restart right after a switch could still find the old account's token there.
     */
    fun flushToken(): Boolean = try {
        val cacheField = StoreAuthentication::class.java.getDeclaredField("authStateCache").apply { isAccessible = true }
        val cache = cacheField.get(StoreStream.getAuthentication())
        val prefsField = cache.javaClass.getDeclaredField("prefs").apply { isAccessible = true }
        (prefsField.get(cache) as android.content.SharedPreferences).edit().commit()
    } catch (_: Throwable) {
        false
    }

    /** The token Discord has saved for the next start, or null. */
    fun storedToken(): String? = try {
        val cacheField = StoreAuthentication::class.java.getDeclaredField("authStateCache").apply { isAccessible = true }
        val cache = cacheField.get(StoreStream.getAuthentication())
        val prefsField = cache.javaClass.getDeclaredField("prefs").apply { isAccessible = true }
        (prefsField.get(cache) as android.content.SharedPreferences).getString("STORE_AUTHED_TOKEN", null)
    } catch (_: Throwable) {
        null
    }

    private fun write(list: List<SavedAccount>) {
        val json = JSONArray()
        for (account in list) json.put(account.toJson())
        prefs.edit().putString(KEY, json.toString()).apply()
    }

    /** The token the app is logged in with now, or null. */
    fun currentToken(): String? = try {
        val auth = StoreStream.getAuthentication()
        val state = StoreAuthentication::class.java.getDeclaredMethod("getAuthState\$app_productionGoogleRelease").invoke(auth)
        state?.javaClass?.getMethod("getToken")?.invoke(state) as String?
    } catch (_: Throwable) {
        null
    }

    /**
     * Once: the accounts the standalone AccountSwitcher plugin saved (its own private preferences, `accounts`:
     * `[{token, id}]`), with their names looked up with their tokens. Ones that don't log in anymore are left out.
     * Blocking.
     */
    fun importLegacy() {
        val ours = prefs
        if (ours.getBoolean("legacyImported", false)) return
        try {
            val legacy = Utils.appContext.getSharedPreferences("AccountSwitcher", Context.MODE_PRIVATE)
            val list = JSONArray(legacy.getString("accounts", "[]"))
            var i = 0
            while (i < list.length()) {
                val item = list.optJSONObject(i++) ?: continue
                val token = item.optString("token").takeIf { it.isNotEmpty() } ?: continue
                if (all().any { it.token == token }) continue
                val user = me(token) ?: continue
                val id = user.optString("id").toLongOrNull() ?: continue
                save(
                    SavedAccount(
                        id,
                        user.optString("username"),
                        user.optString("global_name").takeIf { !user.isNull("global_name") },
                        user.optString("avatar").takeIf { !user.isNull("avatar") },
                        token,
                    ),
                )
            }
        } catch (_: Throwable) {
        }
        ours.edit().putBoolean("legacyImported", true).apply()
    }

    /** The user [token] logs in as, or null. Blocking. */
    fun me(token: String): JSONObject? = try {
        Http.Request.newDiscordRNRequest("/users/@me", "GET").use { request ->
            request.setHeader("Authorization", token)
            request.setRequestTimeout(15_000)
            request.execute().use { response -> if (response.ok()) JSONObject(response.text()) else null }
        }
    } catch (_: Throwable) {
        null
    }

    /**
     * Whether [token] still logs in (Discord answers /users/@me). Blocking. Null when that couldn't be checked, also
     * when Discord takes longer than [CHECK_TIMEOUT_MS]: a switch waits for this, and goes ahead when it's null.
     */
    fun stillValid(token: String): Boolean? = try {
        Http.Request.newDiscordRNRequest("/users/@me", "GET").use { request ->
            request.setHeader("Authorization", token)
            request.setRequestTimeout(CHECK_TIMEOUT_MS)
            request.execute().use { response ->
                when {
                    response.ok() -> true
                    response.statusCode == 401 || response.statusCode == 403 -> false
                    else -> null
                }
            }
        }
    } catch (_: Throwable) {
        null
    }
}
