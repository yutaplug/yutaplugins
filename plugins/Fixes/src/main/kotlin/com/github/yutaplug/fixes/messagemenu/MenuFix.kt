package com.github.yutaplug.fixes.messagemenu

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.api.PatcherAPI
import com.discord.app.AppBottomSheet
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.modernlayout.SheetCards
import com.google.android.material.bottomsheet.BottomSheetBehavior
import de.robv.android.xposed.XC_MethodHook
import java.lang.reflect.Method

/**
 * One of Discord's menus with its [rows] in the user's order ([MenuLayout], set on [MenuPage]): hidden rows are gone,
 * and the ones behind Show more appear once that's tapped. Rows are only moved and hidden, so each still does what
 * Discord, Fixes or another plugin made it do.
 */
internal abstract class MenuFix(
    id: String,
    title: String,
    description: String,
    val rows: MenuRows,
    /** The menu's method that sets its rows up, from its model. Runs again whenever what the menu is for changes. */
    private val setUp: Method,
) : Fix(id, title, description) {
    /** Also used by the settings page while the fix is off. */
    val layout by lazy { MenuLayout(plugin, rows) }

    private val startChoice = FixChoice(
        rows.settingsKey + "Start",
        "Options shown at first",
        "How many options the menu shows when it opens, before you swipe it up. Open menus fully, in the Other tab, " +
            "always shows them all.",
        listOf("Like Discord" to "") + listOf(3, 4, 5, 6, 7, 8, 10, 12).map { it.toString() to it.toString() } +
            listOf("All of them" to START_ALL),
        "",
    )

    override val fixChoices get() = listOf(startChoice)

    /** Read each time a menu opens. */
    override fun onChoiceChanged(choice: FixChoice) {}

    /** A row of the menu that nothing in Discord changes, by its view id: Show more is a copy of it. */
    protected abstract val plainRowId: String

    /** The layout the menu is made from. */
    protected abstract val menuLayout: String

    /** Adds the fix's own rows, before they're sorted. */
    protected open fun addRows(sheet: AppBottomSheet, list: LinearLayout, model: Any) {}

    /** Called once the rows are in the user's order. */
    protected open fun onPlaced(list: LinearLayout) {}

    /** A tag key has to be a resource id: this one names a view on an unrelated screen (the Nitro page). */
    private val stateTag by lazy { Utils.getResId("view_premium_marketing_nitro_boost_discount", "id") }

    /** One open menu: the rows hidden here, and whether Show more was tapped. Kept in a tag on its list. */
    private class Open {
        val hidden = ArrayList<View>()
        val behindMore = ArrayList<View>()
        var moreRow: View? = null
        var expanded = false
        var start: StartHeight? = null
    }

    /**
     * Notes the rows other plugins add also while the fix is off, so its page already lists them when it's turned on.
     * Runs once per opened menu (and when what it's for changes), and never moves anything.
     */
    fun watchRows(patcher: PatcherAPI) {
        patcher.patch(
            setUp,
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    if (started || call.args[0] == null) return
                    try {
                        val list = rows.listOf(call.thisObject as AppBottomSheet) ?: return
                        // Turned off while this menu was open: its rows may still be moved.
                        // On cards, they're in Modern layout's order after the first time.
                        if (list.getTag(stateTag) == null) read(list, null, SheetCards.of(list) == null)
                    } catch (e: Throwable) {
                        logger.error("Couldn't read the menu's rows", e)
                    }
                }
            },
        )
    }

    override fun start(context: Context) {
        // The highest priority goes first before it and last after it, once every plugin has added its rows.
        patcher.patch(
            setUp,
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val open = rows.listOf(call.thisObject as AppBottomSheet)?.getTag(stateTag) as? Open ?: return
                    // Some plugins set their rows' visibility only once, so each gets its rows back as it left them.
                    for (row in open.hidden) row.visibility = View.VISIBLE
                    for (row in open.behindMore) row.visibility = View.VISIBLE
                    open.hidden.clear()
                    open.behindMore.clear()
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    val model = call.args[0] ?: return
                    try {
                        val sheet = call.thisObject as AppBottomSheet
                        arrange(sheet, rows.listOf(sheet) ?: return, model)
                    } catch (e: Throwable) {
                        logger.error("Couldn't arrange the menu", e)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun arrange(sheet: AppBottomSheet, list: LinearLayout, model: Any) {
        val seen = list.getTag(stateTag) as? Open
        val open = seen ?: Open().also { list.setTag(stateTag, it) }
        try {
            addRows(sheet, list, model)
        } catch (e: Throwable) {
            logger.error("Couldn't add rows to the menu", e)
        }
        val found = read(list, open.moreRow, seen == null)
        if (layout.isChanged) place(sheet, list, open, found)
        val start = choiceOf(startChoice)
        if (start == START_ALL) {
            if (seen == null) openFully(sheet, true)
            return
        }
        val count = start.toIntOrNull() ?: return
        (open.start ?: StartHeight(sheet, list, rows).also { open.start = it }).show(count)
    }

    /** Whether [row] is only out of sight because the user hid it or put it behind Show more. */
    fun isPutAway(list: LinearLayout, row: View): Boolean {
        val open = list.getTag(stateTag) as? Open ?: return false
        return row in open.hidden || row in open.behindMore
    }

    /** Modern layout moved the rows of [list] to its cards, so others may be the first ones now. */
    fun rowsMoved(list: LinearLayout) {
        val start = (list.getTag(stateTag) as? Open)?.start ?: return
        start.show(choiceOf(startChoice).toIntOrNull() ?: return)
    }

    /** Moves and hides the rows the way the user wants them. */
    private fun place(sheet: AppBottomSheet, list: LinearLayout, open: Open, found: Found) {
        val views = found.rows
        val keys = found.keys
        move(list, found.top, views, keys)
        var i = 0
        while (i < views.size) {
            val row = views[i]
            val key = keys[i++] ?: continue
            val place = layout.placeOf(key)
            if (place == Place.HIDDEN) {
                open.hidden.add(row)
                row.visibility = View.GONE
            } else if (place == Place.MORE && !open.expanded) {
                open.behindMore.add(row)
                row.visibility = View.GONE
            }
        }
        onPlaced(list)
        showMoreRow(sheet, list, open)
    }

    /** A menu's rows with their keys (null for ones not shown), under its first [top] views. */
    private class Found(val rows: List<View>, val keys: List<String?>, val top: Int)

    /** The rows in [list] without [moreRow], also noted for the page. */
    private fun read(list: LinearLayout, moreRow: View?, untouched: Boolean): Found {
        val views = ArrayList<View>(list.childCount)
        val keys = ArrayList<String?>(list.childCount)
        var top = 0
        var i = 0
        while (i < list.childCount) {
            val row = list.getChildAt(i++)
            if (rows.isTop(row)) {
                top = i
                continue
            }
            if (row === moreRow) continue
            views.add(row)
            keys.add(if (row.visibility == View.VISIBLE) rows.keyOf(row) else null)
        }
        layout.noteShown(keys, views, untouched)
        return Found(views, keys, top)
    }

    /** Puts [views] in the user's order, under the first [top] views. Nothing is touched when they already are. */
    private fun move(list: LinearLayout, top: Int, views: List<View>, keys: List<String?>) {
        val shown = ArrayList<String>()
        for (key in keys) if (key != null && key !in shown) shown.add(key)
        val sorted = MenuOrder.sort(keys, layout.orderFor(shown))
        var first = 0
        while (first < sorted.size && sorted[first] == first) first++
        if (first == sorted.size) return
        for (row in views) list.removeView(row)
        var i = 0
        while (i < sorted.size) {
            list.addView(views[sorted[i]], Math.min(top + i, list.childCount))
            i++
        }
    }

    private fun showMoreRow(sheet: AppBottomSheet, list: LinearLayout, open: Open) {
        if (open.behindMore.isEmpty()) {
            open.moreRow?.visibility = View.GONE
            return
        }
        val row = open.moreRow ?: newMoreRow(list)?.also { open.moreRow = it }
        if (row == null) {
            // Never leave rows out of reach.
            showRest(open)
            return
        }
        // Always last, also after a plugin added another row.
        if (list.getChildAt(list.childCount - 1) !== row) {
            list.removeView(row)
            list.addView(row)
        }
        row.visibility = View.VISIBLE
        row.setOnClickListener {
            row.visibility = View.GONE
            showRest(open)
            SheetCards.of(list)?.arrange()
            openFully(sheet)
        }
    }

    private fun showRest(open: Open) {
        open.expanded = true
        for (row in open.behindMore) row.visibility = View.VISIBLE
        open.behindMore.clear()
    }

    /** The sheet pulled all the way up. With [only], it has no half-open stop on the way down either. */
    private fun openFully(menu: AppBottomSheet, only: Boolean = false) {
        val sheet = menu.view?.parent as? View ?: return
        try {
            val behavior = BottomSheetBehavior.from(sheet)
            if (only) behavior.skipCollapsed = true
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
        } catch (e: IllegalArgumentException) {
            logger.warn("The menu isn't in a bottom sheet, so it wasn't pulled up")
        }
    }

    /** A copy of one of the menu's own rows (its padding, font and icon spacing) with an arrow down. */
    private fun newMoreRow(list: LinearLayout): View? {
        val source = android.view.LayoutInflater.from(list.context).inflate(Utils.getResId(menuLayout, "layout"), null) as ViewGroup
        val row = source.findViewById<TextView>(Utils.getResId(plainRowId, "id")) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = View.generateViewId()
        row.visibility = View.VISIBLE
        row.text = MenuRows.MORE_LABEL
        val icon = ContextCompat.getDrawable(list.context, Utils.getResId("ic_arrow_down_24dp", "drawable"))?.mutate()
        colorMoreIcon(row, icon)
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        list.addView(row)
        return row
    }

    /** Gives Show more's icon the color of the menu's others, where the row's layout doesn't tint it. */
    protected open fun colorMoreIcon(row: TextView, icon: android.graphics.drawable.Drawable?) {}

    private companion object {
        const val START_ALL = "all"
    }
}
