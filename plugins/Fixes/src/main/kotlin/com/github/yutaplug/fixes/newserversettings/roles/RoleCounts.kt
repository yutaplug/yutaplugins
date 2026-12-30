package com.github.yutaplug.fixes.newserversettings.roles

import android.content.Context
import android.os.SystemClock
import com.aliucord.Logger
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.serverlinks.ServerPages
import org.json.JSONObject
import java.text.NumberFormat

/** How many members each role of a server has. Only the last server's are kept. Main thread only. */
internal object RoleCounts {
    private const val FRESH_MS = 30_000L

    private var guildId = 0L
    private var counts: Map<Long, Int> = emptyMap()

    /** When they were last asked for, or 0 when they have to be again. */
    private var askedAt = 0L
    private var asking = false
    private val waiting = ArrayList<() -> Unit>()

    /** Null when it isn't known, which it never is for @everyone. */
    fun of(guildId: Long, roleId: Long): Int? = if (guildId == this.guildId) counts[roleId] else null

    /** Asks for a server's counts, unless they're new enough. [then] runs once they're there, so it must not hold a view. */
    fun load(guildId: Long, logger: Logger, then: () -> Unit) {
        if (guildId != this.guildId) {
            clear()
            this.guildId = guildId
        }
        if (asking) {
            waiting.add(then)
            return
        }
        if (askedAt != 0L && SystemClock.elapsedRealtime() - askedAt < FRESH_MS) return
        asking = true
        askedAt = SystemClock.elapsedRealtime()
        waiting.add(then)
        ServerPages.load(
            { read(JSONObject(ServerPages.get("/guilds/$guildId/roles/member-counts") ?: "{}")) },
            { found -> if (guildId == this.guildId) finish(found) },
            { e ->
                logger.warn("Couldn't load how many members the roles have", e)
                if (guildId == this.guildId) finish(counts)
            },
        )
    }

    /** After a role was given or taken away: the next [load] asks again. The old ones are shown until then. */
    fun change(guildId: Long, roleId: Long, by: Int) {
        if (guildId != this.guildId) return
        counts[roleId]?.let { counts = counts + (roleId to Math.max(0, it + by)) }
        askedAt = 0L
    }

    fun clear() {
        guildId = 0L
        counts = emptyMap()
        askedAt = 0L
        asking = false
        waiting.clear()
    }

    private fun finish(found: Map<Long, Int>) {
        counts = found
        asking = false
        val told = ArrayList(waiting)
        waiting.clear()
        for (then in told) then()
    }

    fun read(json: JSONObject): Map<Long, Int> {
        val found = HashMap<Long, Int>()
        for (id in json.keys()) found[id.toLongOrNull() ?: continue] = json.optInt(id)
        return found
    }

    /** "12 Members", in the app's language. */
    fun text(context: Context, count: Int): String {
        val number = NumberFormat.getIntegerInstance().format(count.toLong())
        val id = ThemeUi.resourceId("role_member_count_count", "plurals")
        val words = if (id == 0) "" else context.resources.getQuantityString(id, count)
        return if ("{count}" in words) words.replace("{count}", number) else "$number ${if (count == 1) "Member" else "Members"}"
    }
}
