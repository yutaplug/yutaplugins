package com.github.yutaplug.fixes.modernlayout

import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.discord.app.AppBottomSheet
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.messagemenu.MenuFix
import com.github.yutaplug.fixes.messagemenu.MenuIcons
import com.github.yutaplug.fixes.messagemenu.MenuRows
import de.robv.android.xposed.XC_MethodHook
import java.lang.reflect.Method

/**
 * One open menu as in newer Discord: its rows on rounded cards. The rows stay the menu's own children, each drawing its
 * part of a card, since Fixes and other plugins look for them there and add theirs next to them. Kept in a tag on the
 * menu's [list], so it goes with it.
 */
internal abstract class SheetCards<Model>(
    protected val fix: Fix,
    sheet: AppBottomSheet,
    protected val list: LinearLayout,
    private val rows: MenuRows,
    /** Room above the list for the bar at the top, in dp. */
    topRoom: Int,
) {
    protected val context = list.context
    private val menuFix = fix.plugin.fixes.firstOrNull { it is MenuFix && it.rows === rows } as? MenuFix
    private val changed = ArrayList<Undo>()
    private val radius = ThemeUi.dp(context, 16)

    init {
        list.background = SheetHandle(context)
        list.setPaddingRelative(list.paddingStart, ThemeUi.dp(context, topRoom), list.paddingEnd, list.paddingBottom)
        (sheet.view?.parent as? View)?.let { ModernShapes.roundTop(it, ThemeUi.dp(context, 24)) }
    }

    /** Runs whenever what the menu is for changes, after every fix and plugin has set its rows up. */
    abstract fun show(model: Model)

    /** Newer Discord's text for a row, or null to keep it. */
    protected open fun newerText(row: TextView, key: String): String? = null

    /** Newer Discord's icon for a row, or null to keep it. */
    protected open fun newerIcon(row: TextView, key: String): Drawable? = null

    /** Whether the row opens another menu, which its arrow shows. */
    protected open fun opensMore(key: String): Boolean = false

    /**
     * Each row as Discord and the other fixes left it: they may read its text, and the fix that sorts the menu shows the
     * rows' icons in its settings.
     */
    fun undoRows() {
        for (undo in changed) undo.run()
        changed.clear()
    }

    /** Puts the rows that are shown on their cards. Also after Show more, which shows more of them. */
    fun arrange() {
        undoRows()
        val found = ArrayList<Row>()
        var top = 0
        var i = 0
        var before: Row? = null
        // The user's own order, which the rows are in already, and their cards.
        val layout = menuFix?.takeIf { it.started && it.layout.isChanged }?.layout
        while (i < list.childCount) {
            val view = list.getChildAt(i++)
            if (rows.isTop(view)) {
                top = i
                continue
            }
            val key = rows.keyOf(view)
            // One without any text stays under the row above it.
            before = Row(view, key, if (key == null) before?.place ?: 0 else rows.cards.placeOf(key))
            found.add(before)
        }
        val order = if (layout != null) found else found.sortedBy { it.place }
        if (order != found) {
            for (row in found) list.removeView(row.view)
            for ((at, row) in order.withIndex()) list.addView(row.view, Math.min(top + at, list.childCount))
        }
        val shown = order.filter { it.key != null && it.view.visibility == View.VISIBLE }
        val chosen = layout?.allCards()
        draw(shown, shown.map { if (chosen == null) rows.cards.cardOf(it.key!!) else chosen[it.key!!] ?: MORE_CARD })
        menuFix?.takeIf { it.started }?.rowsMoved(list)
    }

    private fun draw(shown: List<Row>, cards: List<Int>) {
        var i = 0
        while (i < shown.size) {
            val row = shown[i]
            val first = i == 0 || cards[i - 1] != cards[i]
            val last = i == shown.size - 1 || cards[i + 1] != cards[i]
            place(row.view, first, last, i == 0)
            (row.view as? TextView)?.let { dress(it, row.key!!) }
            i++
        }
    }

    private fun place(view: View, first: Boolean, last: Boolean, top: Boolean) {
        val params = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val side = ThemeUi.dp(context, SIDE)
        params.marginStart = side
        params.marginEnd = side
        params.topMargin = if (!first) 0 else if (top) side else ThemeUi.dp(context, 24)
        view.layoutParams = params
        view.background = ModernShapes.pressable(
            context,
            CardPiece(
                ModernColors.card(context),
                radius.toFloat(),
                first,
                last,
                ModernColors.line(context),
                ThemeUi.dp(context, SIDE + ICON + ICON_GAP),
                Math.max(1, ThemeUi.dp(context, 1) / 2),
            ),
            CardPiece(-1, radius.toFloat(), first, last),
        )
    }

    private fun dress(row: TextView, key: String) {
        val danger = rows.isDanger(key)
        val undo = Undo(row)
        changed.add(undo)
        row.compoundDrawablePadding = ThemeUi.dp(context, ICON_GAP)
        val shown = iconsOf(row)
        val icon = newerIcon(row, key) ?: copyOf(shown[0])?.let { MenuIcons.solid(it, context) }
        newerText(row, key)?.let { row.text = it }

        val end = if (opensMore(key)) arrow() ?: shown[2] else shown[2]
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, shown[1], end, shown[3])
        val color = if (danger) ModernColors.danger(context) else ModernColors.strong(context)
        if (danger) row.setTextColor(color)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            // Also colors icons the row gets later, like the bookmark's once it's known to be saved.
            row.compoundDrawableTintList = ColorStateList.valueOf(color)
        } else {
            icon?.setTint(color)
        }
        undo.changed()
    }

    /** One with its own color, as the original is also the sorting fix's. Not possible for Forward's. */
    private fun copyOf(icon: Drawable?): Drawable? = icon?.constantState?.newDrawable(context.resources)?.mutate() ?: icon

    private fun arrow(): Drawable? {
        val arrow = ownIcon("new_icon_chevronsmallright") ?: return null
        arrow.setTint(ThemeUi.color(context, "colorInteractiveNormal", 0xFFB9BBBE.toInt()))
        return OwnColor(arrow)
    }

    protected fun string(name: String): String? {
        val id = Utils.getResId(name, "string")
        return if (id == 0) null else context.getString(id)
    }

    protected fun ownIcon(name: String): Drawable? {
        val own = fix.resources ?: return null
        val id = own.getIdentifier(name, "drawable", "com.github.yutaplug.fixes")
        if (id == 0) return null
        return ResourcesCompat.getDrawable(own, id, null)?.mutate()
    }

    private class Row(val view: View, val key: String?, val place: Int)

    /** How a row was before [dress]. What someone else changed since (a bookmark that was just loaded) stays. */
    private class Undo(private val row: TextView) {
        private val text = row.text
        private val icons = iconsOf(row)
        private val tint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) row.compoundDrawableTintList else null
        private var newText = ""
        private var newIcons = icons

        fun changed() {
            newText = row.text.toString()
            newIcons = iconsOf(row)
        }

        fun run() {
            // The tint first: it would color the old icons too.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) row.compoundDrawableTintList = tint
            val now = iconsOf(row)
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(
                if (now[0] === newIcons[0]) icons[0] else now[0],
                now[1],
                if (now[2] === newIcons[2]) icons[2] else now[2],
                now[3],
            )
            if (row.text.toString() == newText) row.text = text
        }
    }

    companion object {
        /** The space next to the cards, and between a card's edge and its icons, in dp. */
        const val SIDE = 16
        private const val ICON = 24
        private const val ICON_GAP = 16

        /** Show more, which is on a card of its own. */
        private const val MORE_CARD = -1

        /** A tag key has to be a resource id: this one names a view on an unrelated screen (the Nitro page). */
        private val tagKey by lazy { Utils.getResId("view_premium_marketing_marketing_title", "id") }

        /** The cards of a menu's [list], or null when it isn't on any. */
        fun of(list: View): SheetCards<*>? = list.getTag(tagKey) as? SheetCards<*>

        /**
         * Puts the menus that [setUp] sets up on cards. It runs again whenever what the menu is for changes: the cards go
         * first before it, and last after it, after every other fix and plugin and also the one that sorts the menu,
         * which has the highest usual priority.
         */
        fun <Model> follow(
            fix: Fix,
            setUp: Method,
            rows: MenuRows,
            make: (AppBottomSheet, LinearLayout) -> SheetCards<Model>,
        ) {
            fix.patcher.patch(
                setUp,
                object : XC_MethodHook(PRIORITY_HIGHEST + 1) {
                    override fun beforeHookedMethod(call: MethodHookParam) {
                        val list = rows.listOf(call.thisObject as AppBottomSheet) ?: return
                        try {
                            of(list)?.undoRows()
                        } catch (e: Throwable) {
                            fix.logger.error("Couldn't give the menu's rows back", e)
                        }
                    }

                    override fun afterHookedMethod(call: MethodHookParam) {
                        val model = call.args[0] ?: return
                        val sheet = call.thisObject as AppBottomSheet
                        val list = rows.listOf(sheet) ?: return
                        try {
                            @Suppress("UNCHECKED_CAST")
                            val cards = of(list) as SheetCards<Model>? ?: make(sheet, list).also { list.setTag(tagKey, it) }
                            @Suppress("UNCHECKED_CAST")
                            cards.show(model as Model)
                        } catch (e: Throwable) {
                            fix.logger.error("Couldn't put the menu on cards", e)
                        }
                    }
                },
            )
        }

        /** The row's icons (start, top, end, bottom), also of a plugin's row that has them set as left and right. */
        private fun iconsOf(row: TextView): Array<Drawable?> {
            val icons = row.compoundDrawablesRelative
            return if (icons[0] == null && icons[2] == null) row.compoundDrawables else icons
        }
    }
}
