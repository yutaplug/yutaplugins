package com.github.yutaplug.fixes.reportmenus

import com.aliucord.Http
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.api.report.MenuAPIResponse
import com.discord.api.report.ReportNode
import com.discord.widgets.mobile_reports.ReportsMenuNode
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Every JSON object in [array], skipping anything else. */
internal fun objects(array: JSONArray?): List<JSONObject> {
    val out = ArrayList<JSONObject>()
    var index = 0
    while (array != null && index < array.length()) {
        array.optJSONObject(index)?.let { out.add(it) }
        index++
    }
    return out
}

/**
 * One report screen's menu as Discord sent it, and what was answered in the questions 126.21 can't show itself
 * ([ReportQuestions]).
 */
internal class ReportMenuState(val successNode: Int, private val nodes: Map<Int, JSONObject>) {
    /** By node, then by question name: the value picked (radio groups and country pickers). */
    val answers = HashMap<Int, LinkedHashMap<String, String>>()

    /** Auto-submit nodes already sent. */
    val autoSent = HashSet<Int>()

    /** Set just before this fix presses Submit for an auto-submit node. */
    var autoPressing = false

    /** Whether the report on its way is an auto-submit's, which stays on its node afterwards. */
    var autoSending = false

    /** The node on screen, for its checkboxes when Submit is pressed. */
    var onScreen: WeakReference<ReportsMenuNode>? = null

    fun node(id: Int): JSONObject? = nodes[id]

    fun questions(id: Int): List<JSONObject> = objects(nodes[id]?.optJSONArray("elements"))

    fun question(id: Int, type: String): JSONObject? = questions(id).firstOrNull { it.optString("type") == type }

    fun answersOf(id: Int): LinkedHashMap<String, String> = answers.getOrPut(id) { LinkedHashMap() }
}

/**
 * 126.21 can only read the report menus of its time: in newer ones, some elements' `data` is an object (radio groups,
 * notices, links...) where it wants `[key, label]` pairs, so the report screen fails to load and closes. This loads the
 * current menu, gives the app a copy with only what it can read, and keeps the whole menu in a [ReportMenuState].
 */
internal object CurrentReportMenu {
    /** Elements 126.21 draws itself. */
    private val appElements = setOf(
        "checkbox", "message_preview", "channel_preview", "guild_directory_entry_preview",
        "guild_scheduled_event_preview", "block_users", "breadcrumbs", "success",
    )

    /** Bottom buttons 126.21 knows. */
    private val appButtons = setOf("next", "submit", "done", "cancel")

    private val menus = WeakHashMap<MenuAPIResponse, ReportMenuState>()
    private val nodes = WeakHashMap<ReportNode, ReportMenuState>()

    @Synchronized
    fun stateOf(menu: MenuAPIResponse): ReportMenuState? = menus[menu]

    @Synchronized
    fun stateOf(node: ReportNode): ReportMenuState? = nodes[node]

    @Synchronized
    fun forget() {
        menus.clear()
        nodes.clear()
    }

    /** Loads report menu [type] for the app. Runs on a background thread. */
    fun load(type: String): MenuAPIResponse {
        val sent = download(type)
        val sentNodes = sent.getJSONObject("nodes")
        val all = LinkedHashMap<Int, JSONObject>()
        for (key in sentNodes.keys()) all[key.toInt()] = sentNodes.getJSONObject(key)
        val skips = skipTargets(all)

        val forApp = JSONObject()
        for (name in sent.keys()) if (name != "nodes") forApp.put(name, sent.get(name))
        val appNodes = JSONObject()
        for ((id, node) in all) appNodes.put(id.toString(), readable(node, skips))
        forApp.put("nodes", appNodes)
        forApp.put("root_node_id", past(sent.getInt("root_node_id"), skips))

        val menu = GsonUtils.gsonRestApi.fromJson(forApp.toString(), MenuAPIResponse::class.java)
        // c() the nodes, d() the first node, e() the success node.
        if (!menu.c().containsKey(menu.d()) || !menu.c().containsKey(menu.e())) throw IllegalStateException("The report menu is incomplete")
        val state = ReportMenuState(menu.e(), all)
        synchronized(this) {
            menus[menu] = state
            for (node in menu.c().values) nodes[node] = state
        }
        return menu
    }

    /** As current Discord asks, so the current menu comes back. */
    private fun download(type: String): JSONObject {
        val request = Http.Request.newDiscordRNRequest("/reporting/menu/$type")
        try {
            request.setRequestTimeout(15_000)
            val response = request.execute()
            response.assertOk()
            return JSONObject(response.text())
        } finally {
            request.close()
        }
    }

    /** [node] with only what 126.21 can read, and its links to "skip" nodes pointing past them. */
    private fun readable(node: JSONObject, skips: Map<Int, Int>): JSONObject {
        val out = JSONObject().put("id", node.getInt("id"))
        for (key in arrayOf("menu_name", "header", "subheader", "info", "description")) {
            if (!node.isNull(key)) out.put(key, node.get(key))
        }
        if (!out.has("header")) out.put("header", "")

        val children = JSONArray()
        val sentChildren = node.optJSONArray("children")
        var index = 0
        while (sentChildren != null && index < sentChildren.length()) {
            val child = sentChildren.optJSONArray(index++) ?: continue
            children.put(JSONArray().put(child.optString(0)).put(past(child.optInt(1), skips)))
        }
        out.put("children", children)

        val elements = JSONArray()
        for (element in objects(node.optJSONArray("elements"))) {
            val type = element.optString("type")
            if (type !in appElements) continue
            val copy = JSONObject()
                .put("type", type)
                .put("name", element.optString("name"))
                .put("should_submit_data", element.optBoolean("should_submit_data"))
            if (type == "checkbox") {
                // Newer rows are [key, label, subtitle, ticked at first]; 126.21 reads [key, label] only.
                val rows = JSONArray()
                val sentRows = element.optJSONArray("data")
                var row = 0
                while (sentRows != null && row < sentRows.length()) {
                    val pair = sentRows.optJSONArray(row++) ?: continue
                    rows.put(JSONArray().put(pair.optString(0)).put(pair.optString(1)))
                }
                copy.put("data", rows)
            }
            elements.put(copy)
        }
        out.put("elements", elements)

        val button = node.optJSONObject("button")
        val type = button?.optString("type")
        if (button != null && type in appButtons) {
            val copy = JSONObject().put("type", type)
            if (type == "next") copy.put("target", past(button.optInt("target"), skips))
            out.put("button", copy)
        }
        return out
    }

    /** Newer Discord goes straight past a node with a "skip" element and a Next button: node to its Next target. */
    private fun skipTargets(all: Map<Int, JSONObject>): Map<Int, Int> {
        val targets = HashMap<Int, Int>()
        for ((id, node) in all) {
            val button = node.optJSONObject("button") ?: continue
            if (button.optString("type") != "next") continue
            if (objects(node.optJSONArray("elements")).any { it.optString("type") == "skip" }) targets[id] = button.optInt("target")
        }
        return targets
    }

    /** Where [id] really leads, past skip nodes. A chain longer than there are skip nodes is a loop: it stops there. */
    private fun past(id: Int, skips: Map<Int, Int>): Int {
        var current = id
        var hops = 0
        while (hops <= skips.size) {
            current = skips[current] ?: return current
            hops++
        }
        return current
    }
}
