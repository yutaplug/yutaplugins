package com.github.yutaplug.fixes.serversettings

import android.content.Context
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.InsteadHook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.aliucord.utils.ReflectUtils
import com.discord.models.domain.ModelAuditLog
import com.discord.models.domain.ModelAuditLogEntry
import com.discord.models.domain.ModelBan
import com.discord.models.domain.ModelInvite
import com.discord.stores.StoreAuditLog
import com.discord.stores.StoreBans
import com.discord.stores.StoreInviteSettings
import com.discord.utilities.resources.DurationUnit
import com.discord.utilities.resources.DurationUtilsKt
import com.github.yutaplug.fixes.Fix
import android.os.CountDownTimer
import android.widget.TextView
import com.discord.widgets.servers.settings.invites.WidgetServerSettingsInstantInvites
import com.discord.widgets.servers.settings.invites.WidgetServerSettingsInstantInvitesListItem
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Server settings pages that broke with Discord's newer API:
 * - Bans: Discord asks for them without a limit, which its server doesn't accept from users anymore, so the list
 *   stayed empty. They're loaded here in pages, a small one first so the list shows quickly.
 * - Audit log: entries can now hold objects and lists of objects where Discord 126.21 only reads plain values,
 *   and one such entry made the whole log fail to load. Those values are turned into their names first.
 * - Invite durations: Discord only knows the durations it offered (30 minutes to 7 days) and crashed on others,
 *   like invites made on newer Discord. Any duration is written out, with Discord's own wording.
 * - Invite countdowns: Discord works out when an invite ends in a number too small for more than about 24 days,
 *   so a 30-day invite showed 00:00:00:00, and it wrapped its day count at 24. The countdown is run here.
 * - New invite links expire after 30 minutes by default, and a short message says when a list couldn't load.
 * - Integrations: only Twitch and YouTube were listed, never bots and apps (see [ServerIntegrations]).
 */
internal class ServerSettingsLists :
    Fix(
        "ServerSettingsFix",
        "Server settings",
        "Fixes the bans list and audit log not loading in server settings, and invites with newer durations " +
            "(like 30 days) not showing or counting down. Bots and apps are listed under Integrations, where you can " +
            "choose who can use their commands, and remove them.",
    ) {
    private var integrations: ServerIntegrations? = null

    /** Servers whose bans are being loaded. */
    private val loadingBans: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    override fun start(context: Context) {
        patchInviteDurations()
        patchInviteCountdowns()
        patchBans()
        patchAuditLog()
        patchInviteDefaults()
        integrations = ServerIntegrations(patcher, logger).also { it.start() }
    }

    override fun stop(context: Context) {
        loadingBans.clear()
    }

    // Bans

    private fun patchBans() {
        patcher.patch(
            StoreBans::class.java.getDeclaredMethod("observeBans", java.lang.Long.TYPE),
            Hook { call ->
                val store = call.thisObject as StoreBans
                val guildId = call.args[0] as Long
                if (loadingBans.add(guildId)) Utils.threadPool.execute { loadBans(store, guildId) }
            },
        )
    }

    private fun loadBans(store: StoreBans, guildId: Long) {
        val storeThread = StoreBans.`access$getDispatcher$p`(store)
        val loaded = HashSet<Long>()
        // Bans still listed from the last time. Only used on the store's thread.
        val listedBefore = HashSet<Long>()
        var page = 0
        try {
            var after = 0L
            while (page <= MAX_BAN_PAGES) {
                val isFirst = page == 0
                val limit = if (isFirst) FIRST_BANS else BANS_PER_PAGE
                val path = withQuery("/guilds/$guildId/bans", "limit" to limit, "after" to after.takeIf { it != 0L })
                val bans = Http.Request.newDiscordRNRequest(path).execute().use { response ->
                    response.assertOk()
                    response.json(GsonUtils.gsonRestApi, Array<ModelBan>::class.java)
                }
                val found = HashMap<Long, ModelBan>()
                for (ban in bans) {
                    val banned = ban.user?.id ?: continue
                    found[banned] = ban
                    // The next page starts after the last user of this one.
                    after = banned
                }
                loaded.addAll(found.keys)
                val isLast = bans.size < limit
                // Each page shows as soon as it's there, as a server with thousands of bans takes a while.
                storeThread.schedule {
                    @Suppress("UNCHECKED_CAST")
                    val servers = StoreBans.`access$getBannedUsers$p`(store) as HashMap<Long, HashMap<Long, ModelBan>>
                    val listed = servers.getOrPut(guildId) { HashMap() }
                    if (isFirst) listedBefore.addAll(listed.keys)
                    listed.putAll(found)
                    if (isLast) for (user in listedBefore) if (user !in loaded) listed.remove(user)
                    store.markChanged()
                }
                page++
                if (isLast) break
            }
        } catch (e: Throwable) {
            logger.warn("Could not load the bans of $guildId", e)
            failed(if (page == 0) "Could not load the bans list." else "Could not load all bans.")
        } finally {
            loadingBans.remove(guildId)
        }
    }

    // Audit log

    private fun patchAuditLog() {
        // Runs on Discord's store thread, like the method it replaces.
        patcher.patch(
            StoreAuditLog::class.java.getDeclaredMethod(
                "fetchAuditLogs",
                java.lang.Long.TYPE,
                StoreAuditLog.AuditLogFilter::class.java,
            ),
            InsteadHook { call ->
                val store = call.thisObject as StoreAuditLog
                val guildId = call.args[0] as Long
                val filter = call.args[1] as StoreAuditLog.AuditLogFilter
                val state = StoreAuditLog.`access$getState$p`(store)
                val before = state.entries?.lastOrNull()?.id
                // Discord's own check: this page was requested already.
                val asked = ReflectUtils.getField(store, LAST_ASKED) as Long? ?: 0L
                if (before == asked) return@InsteadHook null
                ReflectUtils.setField(store, LAST_ASKED, before)
                StoreAuditLog.`access$setState$p`(store, loading(state, guildId))
                store.markChanged()
                Utils.threadPool.execute { loadAuditLog(store, guildId, filter, before) }
                null
            },
        )
    }

    private fun loading(state: StoreAuditLog.AuditLogState, guildId: Long) = state.copy(
        guildId,
        state.users,
        state.entries,
        state.webhooks,
        state.integrations,
        state.guildScheduledEvents,
        state.threads,
        state.selectedItemId,
        state.filter,
        state.deletedTargets,
        true,
    )

    private fun loadAuditLog(store: StoreAuditLog, guildId: Long, filter: StoreAuditLog.AuditLogFilter, before: Long?) {
        try {
            val path = withQuery(
                "/guilds/$guildId/audit-logs",
                "limit" to AUDIT_LOG_PAGE,
                "before" to before,
                "user_id" to filter.userFilter.takeIf { it != 0L },
                "action_type" to filter.actionFilter.takeIf { it != 0 },
            )
            val json = Http.Request.newDiscordRNRequest(path).execute().use { response ->
                response.assertOk()
                response.text()
            }
            val log = GsonUtils.gsonRestApi.fromJson(readableChanges(json), ModelAuditLog::class.java)
            if (log.auditLogEntries == null) ReflectUtils.setField(log, "auditLogEntries", emptyList<ModelAuditLogEntry>())
            StoreAuditLog.`access$handleFetchSuccess`(store, guildId, log)
        } catch (e: Throwable) {
            logger.warn("Could not load the audit log of $guildId", e)
            failed("Could not load the audit log.")
            StoreAuditLog.`access$handleFetchFailure`(store)
        }
    }

    /** The audit log with each change's object values replaced by their name (or ID). */
    private fun readableChanges(json: String): String {
        val root = JSONObject(json)
        val entries = root.optJSONArray("audit_log_entries") ?: return json
        var i = 0
        while (i < entries.length()) {
            val changes = entries.optJSONObject(i)?.optJSONArray("changes")
            var j = 0
            while (changes != null && j < changes.length()) {
                val change = changes.optJSONObject(j)
                if (change != null) {
                    readable(change, "old_value")
                    readable(change, "new_value")
                }
                j++
            }
            i++
        }
        return root.toString()
    }

    private fun readable(change: JSONObject, key: String) {
        when (val raw = change.opt(key)) {
            is JSONObject -> change.put(key, nameOf(raw))
            is JSONArray -> {
                // Lists of roles and the like stay lists of objects, which Discord reads; anything else is dropped.
                val kept = JSONArray()
                var i = 0
                while (i < raw.length()) {
                    val item = raw.opt(i)
                    if (item is JSONObject || item is String || item is Number) kept.put(item)
                    i++
                }
                change.put(key, kept)
            }
        }
    }

    /** [path] with the query parameters that have a value. */
    private fun withQuery(path: String, vararg parameters: Pair<String, Any?>): String {
        val query = parameters.filter { it.second != null }.joinToString("&") { "${it.first}=${it.second}" }
        return if (query.isEmpty()) path else "$path?$query"
    }

    private fun nameOf(value: JSONObject): String {
        val name = value.optString("name")
        if (name.trim().isNotEmpty()) return name
        val id = value.optString("id")
        return if (id.trim().isNotEmpty()) id else value.toString()
    }

    // Invites

    private fun patchInviteDurations() {
        patcher.patch(
            DurationUtilsKt::class.java.getDeclaredMethod("formatInviteExpireAfterString", Context::class.java, Integer.TYPE),
            PreHook { call ->
                val seconds = call.args[1] as Int
                if (seconds in DISCORD_DURATIONS) return@PreHook
                val context = call.args[0] as Context
                call.result = when {
                    seconds % DAY == 0 -> DurationUtilsKt.formatDuration(context, DurationUnit.DAYS, seconds / DAY)
                    seconds % HOUR == 0 -> DurationUtilsKt.formatDuration(context, DurationUnit.HOURS, seconds / HOUR)
                    seconds % MINUTE == 0 -> DurationUtilsKt.formatDuration(context, DurationUnit.MINS, seconds / MINUTE)
                    else -> DurationUtilsKt.formatDuration(context, DurationUnit.SECONDS, seconds)
                }
            },
        )
    }

    private fun patchInviteDefaults() {
        patcher.patch(
            StoreInviteSettings::class.java.getDeclaredMethod("getInviteSettings", java.lang.Long.TYPE),
            Hook { call -> call.result = thirtyMinutes(call.result as ModelInvite.Settings?) },
        )
        patcher.patch(
            StoreInviteSettings::class.java.getDeclaredMethod(
                "generateInvite",
                java.lang.Long.TYPE,
                ModelInvite.Settings::class.java,
            ),
            PreHook { call -> call.args[1] = thirtyMinutes(call.args[1] as ModelInvite.Settings?) },
        )
    }

    private fun thirtyMinutes(settings: ModelInvite.Settings?): ModelInvite.Settings =
        settings?.mergeMaxAge(30 * MINUTE) ?: ModelInvite.Settings(30 * MINUTE)

    private fun failed(message: String) {
        Utils.mainThread.post { Utils.showToast(message) }
    }

    /**
     * Each invite row's countdown, run with the right math: Discord's own timer is stopped, and a timer of this fix's
     * (kept on the countdown view, so a reused row stops the old one) writes the time left in Discord's format.
     */
    private fun patchInviteCountdowns() {
        val row = WidgetServerSettingsInstantInvitesListItem::class.java
        val discordTimer = row.getDeclaredField("countdownTimer").apply { isAccessible = true }
        val shownCode = row.getDeclaredField("currentInviteCode").apply { isAccessible = true }
        val timeId = Utils.getResId("invite_expiration_time", "id")
        patcher.patch(
            row.getDeclaredMethod("onConfigure", Integer.TYPE, WidgetServerSettingsInstantInvites.Model.InviteItem::class.java),
            Hook { call ->
                val item = call.thisObject as WidgetServerSettingsInstantInvitesListItem
                val label = item.itemView.findViewById<TextView>(timeId) ?: return@Hook
                (label.getTag(timeId) as? CountDownTimer)?.cancel()
                label.setTag(timeId, null)
                val invite = (call.args[1] as WidgetServerSettingsInstantInvites.Model.InviteItem).invite
                if (invite.maxAge <= 0) return@Hook
                (discordTimer.get(item) as? CountDownTimer)?.cancel()
                discordTimer.set(item, null)
                shownCode.set(item, null)
                val endsAt = invite.createdAt + invite.maxAge * 1000L
                val left = endsAt - System.currentTimeMillis()
                label.text = countdown(left)
                if (left <= 0) return@Hook
                val ticking = object : CountDownTimer(left, 1000L) {
                    override fun onTick(remaining: Long) {
                        label.text = countdown(remaining)
                    }

                    override fun onFinish() {
                        label.text = countdown(0L)
                    }
                }
                label.setTag(timeId, ticking)
                ticking.start()
            },
        )
    }

    /** Days, hours, minutes and seconds left, as Discord shows them (days aren't cut at 24). */
    private fun countdown(millis: Long): String {
        val seconds = Math.max(0L, millis / 1000)
        return String.format(Locale.ROOT, "%02d:%02d:%02d:%02d", seconds / DAY, seconds % DAY / HOUR, seconds % HOUR / MINUTE, seconds % MINUTE)
    }

    private companion object {
        /** StoreAuditLog's note of the last page it asked for, read and set as Discord does. */
        const val LAST_ASKED = "cutoffTimestamp"
        const val FIRST_BANS = 100
        const val BANS_PER_PAGE = 1000

        /** How many full pages are loaded after the first one. */
        const val MAX_BAN_PAGES = 10
        const val AUDIT_LOG_PAGE = 50
        const val MINUTE = 60
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR

        /** The durations Discord 126.21 has its own text for. */
        val DISCORD_DURATIONS = setOf(0, 30 * MINUTE, HOUR, 6 * HOUR, 12 * HOUR, DAY, 7 * DAY)
    }
}
