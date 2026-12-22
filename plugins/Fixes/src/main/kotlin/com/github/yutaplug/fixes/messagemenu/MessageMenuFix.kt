package com.github.yutaplug.fixes.messagemenu

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.api.PatcherAPI
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.google.android.material.bottomsheet.BottomSheetBehavior
import de.robv.android.xposed.XC_MethodHook

/**
 * The menu from holding a message, with its rows in the user's order ([MenuLayout], set on [MessageMenuPage]): hidden
 * rows are gone, and the ones behind Show more appear once that's tapped. Rows are only moved and hidden, so each still
 * does what Discord, Fixes or another plugin made it do.
 */
internal class MessageMenuFix :
    Fix(
        "HideMessageChatActions",
        "Message menu",
        "Hide the options you don't use in the menu from holding a message, drag the others into the order you want, " +
            "and put the ones you rarely need behind \"Show more\". Options added by Fixes and other plugins work too.",
    ) {
    /** Also used by the settings page while the fix is off. */
    val layout by lazy { MenuLayout(plugin) }

    private val startChoice = FixChoice(
        "messageMenuStart",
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

    private val authorRows by lazy { AuthorRows(layout) }

    private val listId by lazy { Utils.getResId("dialog_chat_actions_container", "id") }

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
     * Runs once per opened menu (and when its message changes), and never moves anything.
     */
    fun watchRows(patcher: PatcherAPI) {
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    if (started || call.args[0] == null) return
                    try {
                        val list = rowsOf(call) ?: return
                        // Turned off while this menu was open: its rows may still be moved.
                        if (list.getTag(stateTag) == null) read(list, null, true)
                    } catch (e: Throwable) {
                        logger.error("Couldn't read the message menu's rows", e)
                    }
                }
            },
        )
    }

    override fun start(context: Context) {
        // Runs again whenever the message changes. The highest priority goes first before it and last after it, once
        // every plugin has added its rows.
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val open = rowsOf(call)?.getTag(stateTag) as? Open ?: return
                    // Some plugins set their rows' visibility only once, so each gets its rows back as it left them.
                    for (row in open.hidden) row.visibility = View.VISIBLE
                    for (row in open.behindMore) row.visibility = View.VISIBLE
                    open.hidden.clear()
                    open.behindMore.clear()
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    val model = call.args[0] as? WidgetChatListActions.Model ?: return
                    try {
                        arrange(call.thisObject as WidgetChatListActions, rowsOf(call) ?: return, model)
                    } catch (e: Throwable) {
                        logger.error("Couldn't arrange the message menu", e)
                    }
                }
            },
        )
    }

    private fun rowsOf(call: XC_MethodHook.MethodHookParam): LinearLayout? =
        (call.thisObject as WidgetChatListActions).view?.findViewById(listId)

    private fun arrange(menu: WidgetChatListActions, list: LinearLayout, model: WidgetChatListActions.Model) {
        val seen = list.getTag(stateTag) as? Open
        val open = seen ?: Open().also { list.setTag(stateTag, it) }
        try {
            authorRows.update(menu, list, model)
        } catch (e: Throwable) {
            logger.error("Couldn't add Message and Mention to the message menu", e)
        }
        val found = read(list, open.moreRow, seen == null)
        if (layout.isChanged) place(menu, list, open, found)
        val start = choiceOf(startChoice)
        if (start == START_ALL) {
            if (seen == null) openFully(menu, true)
            return
        }
        val count = start.toIntOrNull() ?: return
        (open.start ?: StartHeight(menu, list).also { open.start = it }).show(count)
    }

    /** Moves and hides the rows the way the user wants them. */
    private fun place(menu: WidgetChatListActions, list: LinearLayout, open: Open, found: Found) {
        val rows = found.rows
        val keys = found.keys
        move(list, found.top, rows, keys)
        var i = 0
        while (i < rows.size) {
            val row = rows[i]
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
        showMoreRow(menu, list, open)
    }

    /** A menu's rows with their keys (null for ones not shown), under its first [top] views. */
    private class Found(val rows: List<View>, val keys: List<String?>, val top: Int)

    /** The rows in [list] without [moreRow], also noted for the page. */
    private fun read(list: LinearLayout, moreRow: View?, untouched: Boolean): Found {
        val rows = ArrayList<View>(list.childCount)
        val keys = ArrayList<String?>(list.childCount)
        var top = 0
        var i = 0
        while (i < list.childCount) {
            val row = list.getChildAt(i++)
            // The emojis to react with stay on top.
            if (row is RecyclerView) {
                top = i
                continue
            }
            if (row === moreRow) continue
            rows.add(row)
            keys.add(if (row.visibility == View.VISIBLE) MenuLayout.keyOf(row) else null)
        }
        layout.noteShown(keys, rows, untouched)
        return Found(rows, keys, top)
    }

    /** Puts [rows] in the user's order, under the first [top] views. Nothing is touched when they already are. */
    private fun move(list: LinearLayout, top: Int, rows: List<View>, keys: List<String?>) {
        val shown = ArrayList<String>()
        for (key in keys) if (key != null && key !in shown) shown.add(key)
        val sorted = MenuOrder.sort(keys, layout.orderFor(shown))
        var first = 0
        while (first < sorted.size && sorted[first] == first) first++
        if (first == sorted.size) return
        for (row in rows) list.removeView(row)
        var i = 0
        while (i < sorted.size) {
            list.addView(rows[sorted[i]], Math.min(top + i, list.childCount))
            i++
        }
    }

    private fun showMoreRow(menu: WidgetChatListActions, list: LinearLayout, open: Open) {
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
            openFully(menu)
        }
    }

    private fun showRest(open: Open) {
        open.expanded = true
        for (row in open.behindMore) row.visibility = View.VISIBLE
        open.behindMore.clear()
    }

    /** The sheet pulled all the way up. With [only], it has no half-open stop on the way down either. */
    private fun openFully(menu: WidgetChatListActions, only: Boolean = false) {
        val sheet = menu.view?.parent as? View ?: return
        try {
            val behavior = BottomSheetBehavior.from(sheet)
            if (only) behavior.skipCollapsed = true
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
        } catch (e: IllegalArgumentException) {
            logger.warn("The message menu isn't in a bottom sheet, so it wasn't pulled up")
        }
    }

    /** The menu's own Copy Text row (its padding, font and tinted icon) with an arrow down. */
    private fun newMoreRow(list: LinearLayout): View? {
        val source = LayoutInflater.from(list.context)
            .inflate(Utils.getResId("widget_chat_list_actions", "layout"), null) as ViewGroup
        val row = source.findViewById<TextView>(Utils.getResId("dialog_chat_actions_copy", "id")) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = View.generateViewId()
        row.text = "Show more"
        val icon = ContextCompat.getDrawable(list.context, Utils.getResId("ic_arrow_down_24dp", "drawable"))
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        list.addView(row)
        return row
    }

    override fun stop(context: Context) {}

    private companion object {
        const val START_ALL = "all"
    }
}
