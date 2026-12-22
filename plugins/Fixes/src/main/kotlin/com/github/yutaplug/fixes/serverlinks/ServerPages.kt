package com.github.yutaplug.fixes.serverlinks

import android.content.Context
import android.graphics.Color
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Http
import com.aliucord.Utils
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R
import org.json.JSONArray
import org.json.JSONObject

/** What the Server Guide and Linked Roles pages share: requests, reading JSON and their texts. */
internal object ServerPages {
    /** A response's text, or null when Discord has nothing (204). Blocking; throws when Discord refuses. */
    fun get(path: String): String? = Http.Request.newDiscordRNRequest(path, "GET").use { request ->
        request.setRequestTimeout(20_000).execute().use { response ->
            if (!response.ok()) throw IllegalStateException("Discord refused it (HTTP ${response.statusCode})")
            if (response.statusCode == 204) null else response.text().takeIf { it.isNotEmpty() }
        }
    }

    fun objects(array: JSONArray?): List<JSONObject> {
        val found = ArrayList<JSONObject>()
        var i = 0
        while (array != null && i < array.length()) array.optJSONObject(i++)?.let { found.add(it) }
        return found
    }

    /** optString gives "null" for a null. */
    fun text(json: JSONObject?, name: String): String = if (json == null || json.isNull(name)) "" else json.optString(name)

    fun id(json: JSONObject?, name: String): Long = text(json, name).toLongOrNull() ?: 0L

    /** The page's own look: Discord's screen color, without the side margins its cards bring themselves. */
    fun prepare(page: LinearLayout) {
        val context = page.context
        page.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        page.setPadding(0, ThemeUi.dp(context, 8), 0, ThemeUi.dp(context, 16))
    }

    fun header(context: Context, title: String) = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
        text = title
        textSize = 16f
        val side = ThemeUi.dp(context, 12)
        setPadding(side, ThemeUi.dp(context, 8), side, ThemeUi.dp(context, 8))
    }

    fun note(context: Context, words: String) = TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
        text = words
        val side = ThemeUi.dp(context, 12)
        setPadding(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 12))
    }

    /** Loads in the background, then shows the result or the error on the main thread. */
    fun <T> load(work: () -> T, show: (T) -> Unit, failed: (Throwable) -> Unit) {
        Utils.threadPool.execute {
            try {
                val made = work()
                Utils.mainThread.post { show(made) }
            } catch (e: Throwable) {
                Utils.mainThread.post { failed(e) }
            }
        }
    }
}
