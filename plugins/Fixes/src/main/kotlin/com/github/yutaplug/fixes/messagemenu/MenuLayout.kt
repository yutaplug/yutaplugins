package com.github.yutaplug.fixes.messagemenu

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Logger
import com.aliucord.PluginManager
import com.github.yutaplug.fixes.Fixes
import org.json.JSONArray
import org.json.JSONObject

/**
 * A menu's rows and where the user wants them. Discord's rows are known by their ids, rows added by Fixes and other
 * plugins by their text (their ids are new on every start). Those in [MenuRows.rows] are listed while what adds them is
 * on, any other plugin's once the menu has shown them.
 */
internal class MenuLayout(private val plugin: Fixes, val menu: MenuRows) {
    private val settings get() = plugin.settings

    // What it's saved under.
    private val knownRows = menu.settingsKey + "KnownRows"
    private val knownPlugins = menu.settingsKey + "Plugins"
    private val savedLayout = menu.settingsKey + "Layout"

    /** Every row the menu has shown and its text, in the menu's own order. */
    private val known = LinkedHashMap<String, String>()

    private val icons = MenuIcons(plugin, menu)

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

    /**
     * Whether the order was made while the menu was on newer Discord's cards. It's then exactly what the user wants
     * there too, with a divider between two cards; an older one, made without them, is only kept within each card.
     */
    var isForCards = false
        private set

    /** The cards the menu is on now, or null when it isn't. */
    private val cards: CardPlaces?
        get() = if (plugin.fixes.any { it.id == menu.modernFix && it.started }) menu.cards else null

    init {
        for (row in menu.rows) if (row.from == null) known[row.key] = ""
        try {
            val seen = JSONArray(settings.getString(knownRows, "[]"))
            val labels = LinkedHashMap<String, String>()
            var i = 0
            while (i < seen.length()) {
                val row = seen.getJSONArray(i++)
                labels[row.getString(0)] = row.getString(1)
            }
            if (labels.isNotEmpty()) remember(MenuOrder.merge(ArrayList(labels.keys), ArrayList(known.keys)), labels)
            val others = JSONObject(settings.getString(knownPlugins, "{}"))
            plugins = HashSet(keys(others, "on"))
            unsure.addAll(keys(others, "unsure"))
            val saved = JSONObject(settings.getString(savedLayout, "{}"))
            order = keys(saved, "order")
            isForCards = saved.optBoolean("cards")
            for (key in keys(saved, "more")) places[key] = Place.MORE
            for (key in keys(saved, "hidden")) places[key] = Place.HIDDEN
            // Saved before there were dividers: the cards were worked out from the rows.
            if (isForCards && !saved.optBoolean("dividers")) {
                order = divide(order) { part -> MenuOrder.cardsOf(part.map { menu.cards.cardOf(it) }) }
            }
        } catch (e: Throwable) {
            Logger("Fixes").error("Couldn't read the saved ${menu.settingsKey}", e)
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

    fun placeOf(key: String): Place = places[key] ?: if (key in menu.hiddenAtFirst && key !in order) Place.HIDDEN else Place.MENU

    /** Whether the user changed anything: otherwise the menu is left alone. */
    val isChanged: Boolean get() = order.isNotEmpty()

    /** Whether the menu is on cards now, which dividers split it into. */
    val isOnCards: Boolean get() = cards != null

    /** The user's order with the rows of [shown] it doesn't have, and on cards with the dividers between them. */
    fun orderFor(shown: List<String>): List<String> {
        val cards = cards
        // A row the order doesn't have yet goes under the one that's above it in the menu, which is on cards now.
        // Worked out from all the rows there, so that it is on the same card whichever others are shown.
        val there = if (cards == null) shown else MenuOrder.merge(ArrayList(known.keys), shown)
        val rows = if (cards == null || !isForCards) there else there.sortedBy { cards.placeOf(it) }
        val all = MenuOrder.merge(order, rows) { placeOf(it) == Place.MENU }
        if (cards == null) return all
        if (isForCards) return Place.values().flatMap { place -> all.filter { placeOf(it) == place } }
        // An order made without the cards is only kept within each of them.
        return divide(all.sortedBy { if (isChanged) cards.cardOf(it) else cards.placeOf(it) }) { part -> part.map { cards.cardOf(it) } }
    }

    /** [rows] by place, with a divider between those on different cards ([cardsOf] a place's rows). */
    private fun divide(rows: List<String>, cardsOf: (List<String>) -> List<Int>): List<String> {
        val all = ArrayList<String>()
        var dividers = 0
        for (place in Place.values()) {
            val part = rows.filter { placeOf(it) == place }
            val on = if (place == Place.HIDDEN) null else cardsOf(part)
            var i = 0
            while (i < part.size) {
                if (on != null && i > 0 && on[i] != on[i - 1]) {
                    val divider = MenuOrder.DIVIDER + dividers++
                    places[divider] = place
                    all.add(divider)
                }
                all.add(part[i++])
            }
        }
        return all
    }

    /** The card of every row the menu has shown, whichever are shown now. */
    fun allCards(): Map<String, Int> = MenuOrder.numberCards(orderFor(emptyList())) { placeOf(it).ordinal }

    /** Every row there can be now, in the page's order, with the dividers when the menu is on cards. */
    fun allRows(): List<String> {
        checkPlugins()
        val added = ArrayList<String>()
        for (row in menu.rows) if (isAdded(row)) added.add(row.key)
        val all = MenuOrder.merge(ArrayList(known.keys), added)
        val here = HashSet(added)
        val listed = orderFor(all).filter {
            if (MenuOrder.isDivider(it)) isOnCards else it in here || (known.containsKey(it) && isOthers(it) && it !in unsure)
        }
        return MenuOrder.withoutSpareDividers(listed) { placeOf(it).ordinal }
    }

    /** Whether [key] is a row of a plugin that isn't in [MenuRows.rows], or one in there that another plugin was seen adding. */
    private fun isOthers(key: String): Boolean {
        val row = menu.row(key) ?: return true
        return row.from != null && key in seen && plugin.fixes.none { it.id == row.from }
    }

    /** Notices plugins that were turned off or uninstalled, whose rows are gone with them. */
    private fun checkPlugins() {
        val on = HashSet<String>()
        for (name in ArrayList(PluginManager.plugins.keys)) if (PluginManager.isPluginEnabled(name)) on.add(name)
        if (on == plugins) return
        if (!on.containsAll(plugins)) {
            seen.clear()
            for (key in known.keys) if (menu.row(key) == null) unsure.add(key)
        }
        plugins = on
        savePlugins()
    }

    private fun savePlugins() =
        settings.setString(knownPlugins, JSONObject().put("on", JSONArray(plugins)).put("unsure", JSONArray(unsure)).toString())

    private fun isAdded(row: MenuRows.Row): Boolean {
        val from = row.from ?: return true
        val fix = plugin.fixes.firstOrNull { it.id == from }
        // Also the old plugin a fix replaces, while that's the one that's on.
        if (PluginManager.plugins.containsKey(from) && PluginManager.isPluginEnabled(from)) return true
        return fix != null && fix.started && (row.option == null || settings.getBool(row.option, row.optionDefault))
    }

    fun labelOf(key: String, context: Context): String {
        menu.otherLabel(key, plugin)?.let { return context.getString(idOf(it, "string", context)) }
        val shown = known[key]
        if (!shown.isNullOrEmpty()) return shown
        if (key.startsWith(MenuRows.TEXT_KEY)) return key.substring(MenuRows.TEXT_KEY.length)
        val name = menu.row(key)?.label ?: return key
        val text = idOf(name, "string", context)
        return if (text == 0) name else context.getString(text)
    }

    /** Not Utils.getResId: some of these names are ids or theme attributes too, and it mixes the two up. */
    private fun idOf(name: String, type: String, context: Context) = context.resources.getIdentifier(name, type, "com.discord")

    /** The row's icon, or null for a plugin's row that has none. The page tints them all in one color. */
    fun iconOf(key: String, context: Context): Drawable? = findIcon(key, context)?.let { MenuIcons.solid(it, context) }

    private fun findIcon(key: String, context: Context): Drawable? {
        icons.of(key, context)?.let { return it }
        val row = menu.row(key) ?: return null
        val own = plugin.resources
        val ownIcon = own?.getIdentifier(row.icon, "drawable", "com.github.yutaplug.fixes") ?: 0
        if (own != null && ownIcon != 0) return ResourcesCompat.getDrawable(own, ownIcon, null)?.mutate()
        val id = idOf(menu.otherIcon(key, plugin) ?: row.icon, "drawable", context)
        val icon = (if (id == 0) null else ContextCompat.getDrawable(context, id)?.mutate()) ?: return null
        return menu.shownIcon(row, icon)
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
            val text = MenuRows.textOf(row) ?: continue
            val label = menu.listedText(key, text)
            labels[key] = label
            shown.add(key)
            icons.note(key, row)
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
            all = all.filter { labels.containsKey(it) || it in placed || !it.startsWith(MenuRows.TEXT_KEY) }
        }
        remember(all, labels)
        icons.keepOnly(known.keys)
        val saved = JSONArray()
        for ((key, label) in known) saved.put(JSONArray().put(key).put(label))
        settings.setString(knownRows, saved.toString())
    }

    /** Saves the page's rows, in order, each with its place. */
    fun save(rows: List<Pair<String, Place>>) {
        // Rows that aren't listed now keep the place they had, for when they're back.
        // The page has every divider while the menu is on cards, and otherwise none. One among the hidden rows is gone.
        val before = if (isOnCards) order.filter { !MenuOrder.isDivider(it) } else order
        val listed = rows.filter { !MenuOrder.isDivider(it.first) || it.second != Place.HIDDEN }
        order = MenuOrder.merge(listed.map { it.first }, before)
        for ((key, place) in listed) places[key] = place
        if (isOnCards) isForCards = true
        val all = JSONArray()
        val more = JSONArray()
        val hidden = JSONArray()
        for (key in order) {
            all.put(key)
            val place = placeOf(key)
            if (place != Place.MENU) (if (place == Place.MORE) more else hidden).put(key)
        }
        val saved = JSONObject().put("order", all).put("more", more).put("hidden", hidden).put("cards", isForCards).put("dividers", isForCards)
        settings.setString(savedLayout, saved.toString())
    }

    /** Back to the menu as Discord and the plugins make it. */
    fun reset() {
        order = emptyList()
        places.clear()
        isForCards = false
        settings.remove(savedLayout)
    }

    private companion object {
        const val MOST_ROWS = 60
    }
}
