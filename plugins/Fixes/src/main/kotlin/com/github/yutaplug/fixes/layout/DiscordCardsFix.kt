package com.github.yutaplug.fixes.layout

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.discord.widgets.settings.WidgetSettings
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.CardPiece
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.modernlayout.ModernShapes
import de.robv.android.xposed.XC_MethodHook
import java.util.WeakHashMap

/**
 * User Settings with each section's rows on a rounded card, like newer Discord. The rows stay where they are and each
 * draws its part of the card, since Discord, plugins and other fixes look for them there: rows plugins add are on the
 * cards too, and it works with Collapsible settings, which only moves a section's rows into a container.
 */
internal class DiscordCardsFix :
    Fix(
        "DiscordSettingsCards",
        "Discord settings on cards",
        "Puts each section of User Settings on a rounded card, like newer Discord, also Aliucord's and plugins'. With " +
            "Newer server settings on, a server's settings are on cards too.",
    ) {
    override val alsoReplaces get() = listOf("Cards")

    /** How a row was, and which part of a card it draws now. Never holds the row itself. */
    private class Before(val background: Drawable?, val textPadding: Int) {
        var first = false
        var last = false
        var drawn = false
    }

    private val rows = WeakHashMap<View, Before>()
    private val dividers = WeakHashMap<View, Boolean>()

    /** The lists that got room under their last card. */
    private val lists = WeakHashMap<View, Int>()

    /**
     * A list that got higher or lower has other rows now: a plugin can add its own at any time (DedicatedPluginSettings
     * does 2 seconds after the screen opened) or show one more. Arranging changes nothing when it's all in place.
     */
    private val resized = View.OnLayoutChangeListener { list, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop) {
            list.post {
                try {
                    arrangeList(list as ViewGroup)
                } catch (e: Throwable) {
                    logger.error("Couldn't put new settings on cards", e)
                }
            }
        }
    }

    override fun start(context: Context) {
        // Above the highest, so after the hooks that add rows and after Collapsible settings. That one moves the rows on
        // the next frame, so this waits for it too. Also runs each time the screen comes back to the front, so turning
        // this on applies to the one still open below.
        patcher.patch(
            WidgetSettings::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            object : XC_MethodHook(PRIORITY_HIGHEST + 1) {
                override fun afterHookedMethod(call: MethodHookParam) = arrangeSoon(call.thisObject as WidgetSettings)
            },
        )
        // Discord shows and hides rows here, like Developer Options. It's what calls the screen's configureUI, which is
        // private, so Android may build it into its caller, where a hook on it wouldn't run.
        val update = Class.forName("com.discord.widgets.settings.WidgetSettings\$onViewBoundOrOnResume\$1")
        var holder: Class<*>? = update
        while (holder != null && holder.declaredFields.none { it.name == "receiver" }) holder = holder.superclass
        val screenOf = holder!!.getDeclaredField("receiver").apply { isAccessible = true }
        patcher.patch(
            update.getDeclaredMethod("invoke", Any::class.java),
            object : XC_MethodHook() {
                override fun afterHookedMethod(call: MethodHookParam) {
                    arrangeSoon(screenOf.get(call.thisObject) as? WidgetSettings ?: return)
                }
            },
        )
    }

    override fun stop(context: Context) {
        for ((row, before) in ArrayList(rows.entries)) {
            row ?: continue
            row.background = before.background
            if (row is RecyclerView) CardList.undo(row)
            labelOf(row)?.compoundDrawablePadding = before.textPadding
            (row.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                it.marginStart = 0
                it.marginEnd = 0
                row.layoutParams = it
            }
        }
        rows.clear()
        for (divider in ArrayList(dividers.keys)) divider?.alpha = 1f
        dividers.clear()
        for ((list, room) in ArrayList(lists.entries)) {
            list?.removeOnLayoutChangeListener(resized)
            list?.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, list.paddingBottom - room)
        }
        lists.clear()
    }

    private fun arrangeSoon(screen: WidgetSettings) {
        val view = screen.view ?: return
        view.post {
            // Turned off in the meantime.
            if (!started) return@post
            try {
                arrange(view)
            } catch (e: Throwable) {
                logger.error("Couldn't put the settings on cards", e)
            }
        }
    }

    private fun arrange(screen: View) {
        arrangeList(screen.findViewById<View>(ThemeUi.resourceId("user_settings_header", "id"))?.parent as? ViewGroup ?: return)
    }

    /** Puts the rows in [list] on cards while this is on. Newer server settings calls it for its list too. */
    fun arrangeList(list: ViewGroup) {
        if (!started) return
        if (!lists.containsKey(list)) {
            val room = ThemeUi.dp(list.context, SIDE)
            lists[list] = room
            list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, list.paddingBottom + room)
            list.addOnLayoutChangeListener(resized)
        }
        val card = ArrayList<View>()
        collect(list, card)
        draw(card)
    }

    /** Adds the rows in [group] to [card], and draws the card each time a header or divider ends it. */
    private fun collect(group: ViewGroup, card: ArrayList<View>) {
        val upsell = ThemeUi.resourceId("notification_upsell", "id")
        val nitro = ThemeUi.resourceId("nitro_settings_container", "id")
        var i = 0
        while (i < group.childCount) {
            val view = group.getChildAt(i++)
            when {
                view.id == upsell -> {}
                view is TextView -> if (isHeader(view)) draw(card) else if (view.visibility == View.VISIBLE) card.add(view)
                view is ViewGroup -> {
                    // A section's container: Nitro's, which can be tapped as a whole, or Collapsible settings' own.
                    val holdsRows = view is LinearLayout && view.orientation == LinearLayout.VERTICAL &&
                        (view.id == nitro || !view.hasOnClickListeners())
                    if (holdsRows) collect(view, card) else if (view.visibility == View.VISIBLE) card.add(view)
                    if (view is RecyclerView) {
                        val side = ThemeUi.dp(view.context, SIDE)
                        CardList.dress(view, side, ThemeUi.dp(view.context, SIDE + ICON + SIDE))
                    }
                }
                view is ImageView -> {}
                else -> {
                    // The line between two sections. Discord shows and hides one itself, so it's only made see-through.
                    draw(card)
                    if (!dividers.containsKey(view)) {
                        dividers[view] = true
                        view.alpha = 0f
                    }
                }
            }
        }
    }

    /**
     * Text without an icon. A plugin's row without one can be tapped, and a header made foldable has an arrow. That can
     * be where a row has its icon (DedicatedPluginSettings), so text in Discord's header style, all capitals, is one too.
     */
    private fun isHeader(view: TextView): Boolean {
        if (view.transformationMethod?.getTransformation("a", view)?.toString() == "A") return true
        val icons = view.compoundDrawablesRelative
        if (icons[0] != null || view.compoundDrawables[0] != null) return false
        return !view.hasOnClickListeners() || icons[2] != null
    }

    private fun draw(card: ArrayList<View>) {
        var i = 0
        while (i < card.size) {
            draw(card[i], i == 0, i == card.size - 1)
            i++
        }
        card.clear()
    }

    private fun draw(row: View, first: Boolean, last: Boolean) {
        val context = row.context
        val label = labelOf(row)
        val side = ThemeUi.dp(context, SIDE)
        val before = rows[row] ?: Before(row.background, label?.compoundDrawablePadding ?: 0).also { rows[row] = it }
        val params = row.layoutParams as? ViewGroup.MarginLayoutParams
        if (params != null && (params.marginStart != side || params.marginEnd != side)) {
            params.marginStart = side
            params.marginEnd = side
            row.layoutParams = params
        }
        if (before.drawn && before.first == first && before.last == last) return
        before.drawn = true
        before.first = first
        before.last = last
        val hasIcon = label != null && (label.compoundDrawablesRelative[0] != null || label.compoundDrawables[0] != null)
        if (hasIcon) label!!.compoundDrawablePadding = side
        val radius = ThemeUi.dp(context, 16).toFloat()
        row.background = ModernShapes.pressable(
            context,
            CardPiece(
                ModernColors.card(context),
                radius,
                first,
                last,
                ModernColors.line(context),
                if (hasIcon) ThemeUi.dp(context, SIDE + ICON + SIDE) else side,
                Math.max(1, ThemeUi.dp(context, 1) / 2),
            ),
            CardPiece(Color.WHITE, radius, first, last),
        )
    }

    /** The row's text: itself, or the first one in a row made of several views, like Set Status. */
    private fun labelOf(row: View): TextView? = row as? TextView ?: (row as? ViewGroup)?.getChildAt(0) as? TextView

    private companion object {
        /** The space next to the cards, and around a row's icon, in dp. */
        const val SIDE = 16
        const val ICON = 24
    }
}
