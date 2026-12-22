package com.github.yutaplug.fixes.messagemenu

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Logger
import com.aliucord.PluginManager
import com.aliucord.Utils
import com.github.yutaplug.fixes.Fixes
import com.github.yutaplug.fixes.forward.ForwardFix
import org.json.JSONArray
import org.json.JSONObject

/**
 * The message menu's rows and where the user wants them. Discord's rows are known by their ids, rows added by Fixes and
 * other plugins by their text (their ids are new on every start). Those in [ROWS] are listed while what adds them is on,
 * any other plugin's once the menu has shown them.
 */
internal class MenuLayout(private val plugin: Fixes) {
    private val settings get() = plugin.settings

    /** Every row the menu has shown and its text, in the menu's own order. */
    private val known = LinkedHashMap<String, String>()

    /** The icons of rows seen since the app started, for the page. Only their shared state, which holds no screen. */
    private val icons = HashMap<String, Drawable.ConstantState>()

    /** Rows the menu showed since the app started or a plugin went away. */
    private val seen = HashSet<String>()

    /**
     * Other plugins' rows not shown since a plugin went away. Nothing tells whose a row is, so it may have been that
     * plugin's: these aren't listed until the menu shows them again. Where the user put them is kept.
     */
    private val unsure = HashSet<String>()

    /** The plugins that were on when this was last checked. */
    private var plugins: Set<String> = emptySet()

    /** The user's order of all rows, empty until they change something. */
    private var order: List<String> = emptyList()
    private val places = HashMap<String, Place>()

    init {
        for (row in ROWS) if (row.from == null) known[row.key] = ""
        try {
            val seen = JSONArray(settings.getString(KNOWN, "[]"))
            val labels = LinkedHashMap<String, String>()
            var i = 0
            while (i < seen.length()) {
                val row = seen.getJSONArray(i++)
                labels[row.getString(0)] = row.getString(1)
            }
            if (labels.isNotEmpty()) remember(MenuOrder.merge(ArrayList(labels.keys), ArrayList(known.keys)), labels)
            val others = JSONObject(settings.getString(PLUGINS, "{}"))
            plugins = HashSet(keys(others, "on"))
            unsure.addAll(keys(others, "unsure"))
            val saved = JSONObject(settings.getString(LAYOUT, "{}"))
            order = keys(saved, "order")
            for (key in keys(saved, "more")) places[key] = Place.MORE
            for (key in keys(saved, "hidden")) places[key] = Place.HIDDEN
        } catch (e: Throwable) {
            Logger("Fixes").error("Couldn't read the message menu's layout", e)
        }
    }

    private fun keys(from: JSONObject, name: String): List<String> {
        val list = from.optJSONArray(name) ?: return emptyList()
        val found = ArrayList<String>(list.length())
        var i = 0
        while (i < list.length()) found.add(list.getString(i++))
        return found
    }

    private fun remember(keys: List<String>, labels: Map<String, String>) {
        val before = HashMap(known)
        known.clear()
        for (key in keys) known[key] = labels[key] ?: before[key] ?: ""
    }

    fun placeOf(key: String): Place = places[key] ?: if (key in HIDDEN_AT_FIRST && key !in order) Place.HIDDEN else Place.MENU

    /** Whether the user changed anything: otherwise the menu is left alone. */
    val isChanged: Boolean get() = order.isNotEmpty()

    fun orderFor(shown: List<String>): List<String> = MenuOrder.merge(order, shown) { placeOf(it) == Place.MENU }

    /** Every row there can be now, in the page's order. */
    fun allRows(): List<String> {
        checkPlugins()
        val added = ArrayList<String>()
        for (row in ROWS) if (isAdded(row)) added.add(row.key)
        val all = MenuOrder.merge(ArrayList(known.keys), added)
        val here = HashSet(added)
        return orderFor(all).filter { it in here || (known.containsKey(it) && isOthers(it) && it !in unsure) }
    }

    /** Whether [key] is a row of a plugin that isn't in [ROWS], or one in there that another plugin was seen adding. */
    private fun isOthers(key: String): Boolean {
        val row = ROWS.firstOrNull { it.key == key } ?: return true
        return row.from != null && key in seen && plugin.fixes.none { it.id == row.from }
    }

    /** Notices plugins that were turned off or uninstalled, whose rows are gone with them. */
    private fun checkPlugins() {
        val on = HashSet<String>()
        for (name in ArrayList(PluginManager.plugins.keys)) if (PluginManager.isPluginEnabled(name)) on.add(name)
        if (on == plugins) return
        if (!on.containsAll(plugins)) {
            seen.clear()
            for (key in known.keys) if (ROWS.none { it.key == key }) unsure.add(key)
        }
        plugins = on
        savePlugins()
    }

    private fun savePlugins() =
        settings.setString(PLUGINS, JSONObject().put("on", JSONArray(plugins)).put("unsure", JSONArray(unsure)).toString())

    private val copiesLink: Boolean get() = plugin.fixes.any { it.id == "CopyUrlInsteadOfShare" && it.started }

    private fun isAdded(row: Row): Boolean {
        val from = row.from ?: return true
        val fix = plugin.fixes.firstOrNull { it.id == from }
        // Also the old plugin a fix replaces, while that's the one that's on.
        if (PluginManager.plugins.containsKey(from) && PluginManager.isPluginEnabled(from)) return true
        return fix != null && fix.started && (row.option == null || settings.getBool(row.option, true))
    }

    fun labelOf(key: String, context: Context): String {
        // The Copy message link fix turns Share into this.
        if (key == SHARE) return context.getString(Utils.getResId(if (copiesLink) "copy_message_link" else "share", "string"))
        val shown = known[key]
        if (!shown.isNullOrEmpty()) return shown
        if (key.startsWith(TEXT_KEY)) return key.substring(TEXT_KEY.length)
        val name = ROWS.firstOrNull { it.key == key }?.label ?: return key
        val text = Utils.getResId(name, "string")
        return if (text == 0) name else context.getString(text)
    }

    /** The row's icon, or null for a plugin's row the menu hasn't shown since the app started. */
    fun iconOf(key: String, context: Context): Drawable? {
        icons[key]?.let { return it.newDrawable(context.resources).mutate() }
        val row = ROWS.firstOrNull { it.key == key } ?: return null
        val own = plugin.resources
        val ownIcon = own?.getIdentifier(row.icon, "drawable", "com.github.yutaplug.fixes") ?: 0
        if (own != null && ownIcon != 0) return ResourcesCompat.getDrawable(own, ownIcon, null)?.mutate()
        val id = Utils.getResId(if (key == SHARE && copiesLink) "ic_link_white_24dp" else row.icon, "drawable")
        val icon = (if (id == 0) null else ContextCompat.getDrawable(context, id)?.mutate()) ?: return null
        // Its arrow is the reply arrow turned around, like in the menu.
        return if (row.from == "ForwardMessages") ForwardFix.Mirrored(icon) else icon
    }

    /**
     * Notes the [rows] the menu shows and their [keys], so the page can list those Discord doesn't have. [untouched]
     * when they're still in the order Discord and the plugins put them in.
     */
    fun noteShown(keys: List<String?>, rows: List<View>, untouched: Boolean) {
        checkPlugins()
        var changed = false
        val shown = ArrayList<String>()
        val labels = HashMap<String, String>()
        var i = 0
        while (i < keys.size) {
            val key = keys[i]
            val row = rows[i++]
            if (key == null || labels.containsKey(key)) continue
            val text = textOf(row) ?: continue
            val label = when {
                key == PIN -> ""
                key.startsWith(TEXT_KEY) -> key.substring(TEXT_KEY.length)
                else -> text.text.toString().trim()
            }
            labels[key] = label
            shown.add(key)
            text.compoundDrawablesRelative[0]?.constantState?.let { icons[key] = it }
            if (known[key] != label) changed = true
        }
        seen.addAll(shown)
        if (unsure.removeAll(shown)) savePlugins()
        val before = ArrayList(known.keys)
        var all = if (untouched) MenuOrder.merge(shown, before) else MenuOrder.merge(before, shown)
        if (!changed && all == before) return
        // Plugins can name rows after what's in the message: old ones the user never placed are forgotten.
        if (all.size > MOST_ROWS) {
            val placed = HashSet(order)
            all = all.filter { labels.containsKey(it) || it in placed || !it.startsWith(TEXT_KEY) }
        }
        remember(all, labels)
        for (key in ArrayList(icons.keys)) if (!known.containsKey(key)) icons.remove(key)
        val saved = JSONArray()
        for ((key, label) in known) saved.put(JSONArray().put(key).put(label))
        settings.setString(KNOWN, saved.toString())
    }

    /** Saves the page's rows, in order, each with its place. */
    fun save(rows: List<Pair<String, Place>>) {
        // Rows that aren't listed now keep the place they had, for when they're back.
        order = MenuOrder.merge(rows.map { it.first }, order)
        for ((key, place) in rows) places[key] = place
        val all = JSONArray()
        val more = JSONArray()
        val hidden = JSONArray()
        for (key in order) {
            all.put(key)
            val place = placeOf(key)
            if (place != Place.MENU) (if (place == Place.MORE) more else hidden).put(key)
        }
        settings.setString(LAYOUT, JSONObject().put("order", all).put("more", more).put("hidden", hidden).toString())
    }

    /** Back to the menu as Discord and the plugins make it. */
    fun reset() {
        order = emptyList()
        places.clear()
        settings.remove(LAYOUT)
    }

    /** A row of Discord's, or one added by the fix or plugin [from] (while the fix's setting [option] is on). */
    private class Row(val key: String, val label: String, val icon: String, val from: String? = null, val option: String? = null)

    companion object {
        private const val KNOWN = "messageMenuKnownRows"
        private const val PLUGINS = "messageMenuPlugins"
        private const val LAYOUT = "messageMenuLayout"
        private const val TEXT_KEY = "text:"
        private const val ID_PREFIX = "dialog_chat_actions_"
        private const val MOST_ROWS = 60
        private const val LONGEST_KEY = 80

        /** Fixes' own rows ([AuthorRows]), which have their key as their tag. */
        const val MESSAGE = "fixes:message"
        const val MENTION = "fixes:mention"
        private val HIDDEN_AT_FIRST = setOf(MESSAGE, MENTION)

        /** Its text is Pin or Unpin, depending on the message. */
        private const val PIN = "pin"
        private const val SHARE = "share"

        private fun added(label: String, icon: String, from: String, option: String? = null) =
            Row(TEXT_KEY + label, label, icon, from, option)

        /** Discord's rows (by their ids without [ID_PREFIX]) and the known added ones, in the menu's order. */
        private val ROWS = listOf(
            added("View Edit History", "ic_history_white_24dp", "BetterMessageLogger"),
            added("Remove From Log", "ic_delete_24dp", "BetterMessageLogger"),
            Row("resend", "resend_message", "ic_resend_24dp"),
            Row("edit", "edit", "ic_edit_24dp"),
            added("Edit Locally", "ic_edit_24dp", "EditMessagesLocally"),
            Row("reply", "message_action_reply", "ic_reply_24dp"),
            added("Forward", "ic_reply_24dp", "ForwardMessages"),
            Row("start_thread", "create_thread", "ic_thread"),
            Row("copy", "copy_text", "ic_copy_24dp"),
            added("Copy Message Link", "ic_link_white_24dp", "MessageLinkContext"),
            added("Copy Translated Text", "ic_copy_24dp", "TranslateMessages"),
            Row("delete", "delete", "ic_delete_24dp"),
            Row("profile", "profile", "ic_profile_24dp"),
            Row("manage_reactions", "reactions", "ic_reaction_24dp"),
            Row("remove_all_reactions", "remove_all_reactions", "ic_remove_reaction_24dp"),
            Row("publish", "news_channel_publish", "ic_publish_24dp"),
            Row(PIN, "pin", "ic_pin_24dp"),
            added("Bookmark Message", "ic_bookmark_24dp", "MessageBookmarks"),
            added("Create Reminder", "ic_clock_24dp", "MessageReminders"),
            Row(SHARE, "share", "ic_share_24dp"),
            Row("mark_unread", "mark_unread", "ic_mark_unread_24dp"),
            Row(MESSAGE, "user_profile_message", "ic_chat_message_white_24dp"),
            Row(MENTION, "mention", "ic_mentions_white_24dp"),
            Row("copy_id", "copy_id", "ic_copy_24dp"),
            Row("report", "report", "ic_flag_24dp"),
            added("Search Image", "ic_search_white_24dp", "ReverseImageSearch"),
            added("Apps", "ic_apps_24dp", "MessageApps"),
            added("Copy Raw", "ic_copy_24dp", "ViewRaw", "viewRawShowCopy"),
            added("View Raw", "ic_embed_white_24dp", "ViewRaw", "viewRawShowView"),
            added("Translate", "ic_locale_24dp", "TranslateMessages"),
        )

        private val builtInIds by lazy {
            val ids = HashMap<Int, String>()
            for (row in ROWS) if (row.from == null && row.key !in HIDDEN_AT_FIRST) ids[Utils.getResId(ID_PREFIX + row.key, "id")] = row.key
            ids
        }

        /** Rows whose text depends on the message, with the text they're listed under. */
        private val SAME_ROW = mapOf(
            "Remove Bookmark" to "Bookmark Message",
            "Edit Reminder" to "Create Reminder",
            "Show original" to "Translate",
        )

        /** What [row] is known by, or null for one without any text. */
        fun keyOf(row: View): String? {
            builtInIds[row.id]?.let { return it }
            (row.tag as? String)?.let { if (it in HIDDEN_AT_FIRST) return it }
            val text = textOf(row)?.text?.toString()?.trim() ?: return null
            if (text.isEmpty()) return null
            return TEXT_KEY + (SAME_ROW[text] ?: text.substring(0, Math.min(text.length, LONGEST_KEY)))
        }

        /** The row itself, or the first text in it for a row made of several views. */
        private fun textOf(row: View): TextView? {
            if (row is TextView) return row
            if (row !is ViewGroup) return null
            var i = 0
            while (i < row.childCount) textOf(row.getChildAt(i++))?.let { return it }
            return null
        }
    }
}
