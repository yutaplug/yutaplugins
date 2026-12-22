package com.github.yutaplug.fixes.messagemenu

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Logger
import com.aliucord.PluginManager
import com.aliucord.Utils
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

    /**
     * Whether the order was made while the menu was on newer Discord's cards. It's then exactly what the user wants
     * there too; an older one, made without them, is only kept within each card.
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

    fun orderFor(shown: List<String>): List<String> {
        val cards = if (isForCards) cards else null
        // A row the order doesn't have yet goes under the one that's above it in the menu, which is on cards now.
        val rows = if (cards == null) shown else shown.sortedBy { cards.placeOf(it) }
        return MenuOrder.merge(order, rows) { placeOf(it) == Place.MENU }
    }

    /** Every row there can be now, in the page's order. */
    fun allRows(): List<String> {
        checkPlugins()
        val added = ArrayList<String>()
        for (row in menu.rows) if (isAdded(row)) added.add(row.key)
        val all = MenuOrder.merge(ArrayList(known.keys), added)
        val here = HashSet(added)
        val listed = orderFor(all).filter { it in here || (known.containsKey(it) && isOthers(it) && it !in unsure) }
        val cards = cards
        return if (cards == null || (isChanged && isForCards)) {
            listed
        } else {
            // The way the cards show them.
            listed.sortedBy { if (isChanged) cards.cardOf(it) else cards.placeOf(it) }
        }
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
        menu.otherLabel(key, plugin)?.let { return context.getString(Utils.getResId(it, "string")) }
        val shown = known[key]
        if (!shown.isNullOrEmpty()) return shown
        if (key.startsWith(MenuRows.TEXT_KEY)) return key.substring(MenuRows.TEXT_KEY.length)
        val name = menu.row(key)?.label ?: return key
        val text = Utils.getResId(name, "string")
        return if (text == 0) name else context.getString(text)
    }

    /** The row's icon, or null for a plugin's row the menu hasn't shown since the app started. */
    fun iconOf(key: String, context: Context): Drawable? = findIcon(key, context)?.let { solid(it, context) }

    /**
     * [icon] without the see-through look many of Discord's have (60%): the page tints them all in one color, which
     * would come out fainter on those.
     */
    private fun solid(icon: Drawable, context: Context): Drawable {
        val width = icon.intrinsicWidth
        val height = icon.intrinsicHeight
        if (width <= 0 || height <= 0) return icon
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, width, height)
        icon.draw(Canvas(picture))
        val pixels = IntArray(width * height)
        picture.getPixels(pixels, 0, width, 0, 0, width, height)
        var most = 0
        for (pixel in pixels) most = Math.max(most, pixel ushr 24)
        if (most == 0 || most == 255) return icon
        var i = 0
        while (i < pixels.size) {
            val pixel = pixels[i]
            pixels[i++] = ((pixel ushr 24) * 255 / most shl 24) or (pixel and 0xFFFFFF)
        }
        picture.setPixels(pixels, 0, width, 0, 0, width, height)
        return BitmapDrawable(context.resources, picture)
    }

    private fun findIcon(key: String, context: Context): Drawable? {
        icons[key]?.let { return it.newDrawable(context.resources).mutate() }
        val row = menu.row(key) ?: return null
        val own = plugin.resources
        val ownIcon = own?.getIdentifier(row.icon, "drawable", "com.github.yutaplug.fixes") ?: 0
        if (own != null && ownIcon != 0) return ResourcesCompat.getDrawable(own, ownIcon, null)?.mutate()
        val id = Utils.getResId(menu.otherIcon(key, plugin) ?: row.icon, "drawable")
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
            all = all.filter { labels.containsKey(it) || it in placed || !it.startsWith(MenuRows.TEXT_KEY) }
        }
        remember(all, labels)
        for (key in ArrayList(icons.keys)) if (!known.containsKey(key)) icons.remove(key)
        val saved = JSONArray()
        for ((key, label) in known) saved.put(JSONArray().put(key).put(label))
        settings.setString(knownRows, saved.toString())
    }

    /** Saves the page's rows, in order, each with its place. */
    fun save(rows: List<Pair<String, Place>>) {
        // Rows that aren't listed now keep the place they had, for when they're back.
        order = MenuOrder.merge(rows.map { it.first }, order)
        for ((key, place) in rows) places[key] = place
        isForCards = cards != null
        val all = JSONArray()
        val more = JSONArray()
        val hidden = JSONArray()
        for (key in order) {
            all.put(key)
            val place = placeOf(key)
            if (place != Place.MENU) (if (place == Place.MORE) more else hidden).put(key)
        }
        val saved = JSONObject().put("order", all).put("more", more).put("hidden", hidden).put("cards", isForCards)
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
