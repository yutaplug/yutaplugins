package com.github.yutaplug.fixes.messagemenu

import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.discord.app.AppBottomSheet
import com.github.yutaplug.fixes.Fixes

/** One of Discord's menus: which rows it can have, and how to find them. */
internal abstract class MenuRows(
    /** What the names of its settings start with. */
    val settingsKey: String,
    /** The fix that puts this menu on newer Discord's cards. */
    val modernFix: String,
) {
    /**
     * A row of Discord's, or one added by the fix or plugin [from] (while the fix's setting [option] is on, which is
     * [optionDefault] until it's saved).
     */
    class Row(
        val key: String,
        val label: String,
        val icon: String,
        val from: String? = null,
        val option: String? = null,
        val optionDefault: Boolean = true,
    )

    /** Discord's rows and the known added ones, in the menu's order. */
    abstract val rows: List<Row>

    /** Which card each row is on in newer Discord, and where. */
    abstract val cards: CardPlaces

    /** Rows that aren't in the menu until the user puts them there. They have their key as their tag. */
    open val hiddenAtFirst: Set<String> get() = emptySet()

    /** Discord's rows whose text depends on what the menu is for: they're listed under their usual one. */
    protected open val changingTexts: Set<String> get() = emptySet()

    /** The same for added rows: their other texts, with the one they're listed under. */
    protected open val sameRow: Map<String, String> get() = emptyMap()

    /** The list of rows in [sheet], or null before it has a view. */
    abstract fun listOf(sheet: AppBottomSheet): LinearLayout?

    /** Whether [view] belongs above the rows, whatever their order. */
    abstract fun isTop(view: View): Boolean

    /** The name of the view id Discord's row [key] has. */
    protected open fun idOf(key: String): String = key

    /** The string resource for a row that is something else while a fix is on, or null. */
    open fun otherLabel(key: String, plugin: Fixes): String? = null

    open fun otherIcon(key: String, plugin: Fixes): String? = null

    /** The [icon] of [row] the way the menu shows it. */
    open fun shownIcon(row: Row, icon: Drawable): Drawable = icon

    /** Whether the row deletes, leaves or reports something. */
    open fun isDanger(key: String): Boolean = false

    fun row(key: String): Row? = rows.firstOrNull { it.key == key }

    private val builtInIds by lazy {
        val ids = HashMap<Int, String>()
        for (row in rows) if (row.from == null && row.key !in hiddenAtFirst) ids[Utils.getResId(idOf(row.key), "id")] = row.key
        ids
    }

    /** What [row] is known by, or null for one without any text. */
    fun keyOf(row: View): String? {
        builtInIds[row.id]?.let { return it }
        (row.tag as? String)?.let { if (it in hiddenAtFirst) return it }
        val text = textOf(row)?.text?.toString()?.trim() ?: return null
        if (text.isEmpty()) return null
        return TEXT_KEY + (sameRow[text] ?: text.substring(0, Math.min(text.length, LONGEST_KEY)))
    }

    /** The text [row] with [key] is listed under on the page, empty for Discord's own. */
    fun listedText(key: String, row: TextView): String = when {
        key in changingTexts -> ""
        key.startsWith(TEXT_KEY) -> key.substring(TEXT_KEY.length)
        else -> row.text.toString().trim()
    }

    companion object {
        const val TEXT_KEY = "text:"
        private const val LONGEST_KEY = 80

        /** The row that shows the ones behind it. */
        const val MORE_LABEL = "Show more"
        const val SHOW_MORE = TEXT_KEY + MORE_LABEL

        /** A row that's known by its [label], added by the fix or plugin [from]. */
        fun added(label: String, icon: String, from: String, option: String? = null, optionDefault: Boolean = true) =
            Row(TEXT_KEY + label, label, icon, from, option, optionDefault)

        /** Whether [view] is the menu's header, which has the view [titleId] in it, or the line right under it. */
        fun isHeader(view: View, titleId: Int): Boolean {
            if (view is ViewGroup) return view.findViewById<View>(titleId) != null
            return view.javaClass == View::class.java && view.id == View.NO_ID && (view.parent as? ViewGroup)?.indexOfChild(view) == 1
        }

        /** The row itself, or the first text in it for a row made of several views. */
        fun textOf(row: View): TextView? {
            if (row is TextView) return row
            if (row !is ViewGroup) return null
            var i = 0
            while (i < row.childCount) textOf(row.getChildAt(i++))?.let { return it }
            return null
        }
    }
}

/**
 * The rows of each of a menu's [cards] in newer Discord's order, by their keys. A row that's on none of them goes last
 * on card number [others].
 */
internal class CardPlaces(cards: List<List<String>>, private val others: Int) {
    private val places = HashMap<String, Int>()

    /** Show more's own card, under the others. */
    private val moreCard = cards.size

    init {
        for ((card, keys) in cards.withIndex()) for ((at, key) in keys.withIndex()) places[key] = card * MOST + at
    }

    /** Higher for rows further down. */
    fun placeOf(key: String): Int =
        places[key] ?: if (key == MenuRows.SHOW_MORE) moreCard * MOST else others * MOST + MOST - 1

    fun cardOf(key: String): Int = placeOf(key) / MOST

    private companion object {
        /** More than any card has rows. */
        const val MOST = 1000
    }
}
