package com.github.yutaplug.fixes.layout

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.discord.utilities.drawable.DrawableCompat
import com.discord.widgets.settings.WidgetSettings
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook
import java.util.WeakHashMap

/**
 * Every section of User Settings (Discord's, Aliucord's and the ones plugins add) folds away under its header: tapping
 * the header hides or shows its rows, and an arrow at its end shows which. Which sections are folded is remembered.
 *
 * A section is a header and the rows after it, up to the next divider or header. Its rows are moved into one
 * container right after the header, and only that container is hidden: the rows keep their own visibility, which
 * Discord changes as it likes (Billing, Developer Options), and every row stays the same view, so Discord's and other
 * plugins' references to them keep working. It's done once the screen is built, after every hook adding rows to it.
 */
internal class CollapsibleSettingsFix :
    Fix(
        "CollapsibleSettings",
        "Collapsible settings",
        "Every section of User Settings, Aliucord's and plugins' included, can be folded away by tapping its header. " +
            "Folded sections stay folded.",
    ) {
    /** Headers made foldable; true when this gave them their ripple (they had no background). */
    private val headers = WeakHashMap<TextView, Boolean>()

    /** The containers holding each section's rows. */
    private val sections = WeakHashMap<LinearLayout, Boolean>()

    /** Discord's own headers, in the order they're on the screen. */
    private val headerIds by lazy {
        arrayOf("user_settings_header", "nitro_header", "app_settings_header", "developer_options_header", "app_info_header")
            .map { Utils.getResId(it, "id") }.filter { it != 0 }
    }

    override fun start(context: Context) {
        // Runs right after the screen is built (onViewBound) and each time it comes back to the front, so turning the
        // fix on from Fixes' settings applies to the settings screen still open under it. After-hooks run lowest
        // priority first: this one runs after the hooks adding rows (Aliucord's included), and the sections are made on
        // the next frame, after any they post. Sections already made are left alone.
        patcher.patch(
            WidgetSettings::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    val screen = (call.thisObject as WidgetSettings).view ?: return
                    screen.post {
                        try {
                            arrange(screen)
                        } catch (e: Throwable) {
                            logger.error("Couldn't make the settings sections foldable", e)
                        }
                    }
                }
            },
        )
    }

    private fun arrange(screen: View) {
        val own = headerIds.mapNotNull { screen.findViewById<View>(it) as? TextView }
        val list = own.firstOrNull()?.parent as? ViewGroup ?: return
        arrangeIn(list, own, foldedKeys())
    }

    /** Makes a section of every header in [group], and in the groups inside it that hold their own (Nitro's). */
    private fun arrangeIn(group: ViewGroup, own: List<TextView>, folded: Set<String>) {
        var i = 0
        while (i < group.childCount) {
            val child = group.getChildAt(i)
            if (child is TextView && isHeader(child, own) && !headers.containsKey(child)) {
                try {
                    makeSection(group, child, own, folded)
                } catch (e: Throwable) {
                    logger.error("Couldn't make ${keyOf(child)} foldable", e)
                }
            } else if (child is LinearLayout && !sections.containsKey(child) && child.orientation == LinearLayout.VERTICAL) {
                arrangeIn(child, own, folded)
            }
            i++
        }
    }

    /**
     * A section header: one of Discord's [own], known by their ids however another plugin or theme changed their looks,
     * or one a plugin added. That is text in capitals and as big as any of Discord's, or text with no icon right after a
     * divider: in Discord's layout every divider is followed by a header and every row has an icon, and Aliucord adds
     * its own section the same way, but its header doesn't always look like Discord's, so its section never folded.
     */
    private fun isHeader(view: TextView, own: List<TextView>): Boolean {
        if (view in own) return true
        if (view.transformationMethod != null &&
            own.any { it.textSize == view.textSize && it.transformationMethod?.javaClass == view.transformationMethod?.javaClass }
        ) {
            return true
        }
        return afterDivider(view) && view.compoundDrawablesRelative[0] == null && view.compoundDrawables[0] == null
    }

    private fun afterDivider(view: View): Boolean {
        val group = view.parent as? ViewGroup ?: return false
        val at = group.indexOfChild(view)
        if (at <= 0) return false
        return isDivider(group.getChildAt(at - 1))
    }

    /** A plain view between sections, as Discord's and Aliucord's dividers are. */
    private fun isDivider(view: View) = view !is ViewGroup && view !is TextView && view !is android.widget.ImageView

    private fun makeSection(group: ViewGroup, header: TextView, own: List<TextView>, folded: Set<String>) {
        val start = group.indexOfChild(header) + 1
        val rows = ArrayList<View>()
        var at = start
        while (at < group.childCount) {
            val next = group.getChildAt(at)
            if (endsSection(next, own)) break
            rows.add(next)
            at++
        }
        if (rows.isEmpty()) return
        val section = LinearLayout(group.context).apply { orientation = LinearLayout.VERTICAL }
        for (row in rows) {
            val params = row.layoutParams
            group.removeView(row)
            section.addView(row, params)
        }
        group.addView(section, start, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        sections[section] = true

        val key = keyOf(header)
        var open = key !in folded
        section.visibility = if (open) View.VISIBLE else View.GONE
        val addedRipple = header.background == null
        if (addedRipple) {
            val ripple = TypedValue()
            if (header.context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0) {
                header.setBackgroundResource(ripple.resourceId)
            }
        }
        headers[header] = addedRipple
        showArrow(header, open)
        header.setOnClickListener {
            open = !open
            section.visibility = if (open) View.VISIBLE else View.GONE
            showArrow(header, open)
            setFolded(key, !open)
        }
    }

    /** A divider (a plain view between sections), the next header, or a group holding a section of its own. */
    private fun endsSection(view: View, own: List<TextView>): Boolean {
        if (view is TextView) return isHeader(view, own)
        if (view !is ViewGroup) return true
        return containsHeader(view, own)
    }

    private fun containsHeader(group: ViewGroup, own: List<TextView>): Boolean {
        var i = 0
        while (i < group.childCount) {
            val child = group.getChildAt(i++)
            if (child is TextView && isHeader(child, own)) return true
        }
        return false
    }

    private fun showArrow(header: TextView, open: Boolean) {
        val id = Utils.getResId(if (open) "ic_chevron_down_grey_12dp" else "ic_chevron_right_grey_12dp", "drawable")
        val arrow = if (id == 0) null else DrawableCompat.getDrawable(header.context, id, header.currentTextColor)
        val current = header.compoundDrawablesRelative
        header.setCompoundDrawablesRelativeWithIntrinsicBounds(current[0], current[1], arrow, current[3])
    }

    /** The saved name of a header: its view id's name when it has one (it doesn't change with the language). */
    private fun keyOf(header: TextView): String {
        if (header.id != View.NO_ID) {
            try {
                return header.resources.getResourceEntryName(header.id)
            } catch (_: Throwable) {
            }
        }
        return header.text?.toString().orEmpty()
    }

    private fun foldedKeys(): Set<String> {
        val saved = settings.getString(FOLDED_KEY, "")
        if (saved.isEmpty()) return emptySet()
        return saved.split('\n').filter { it.isNotEmpty() }.toHashSet()
    }

    private fun setFolded(key: String, folded: Boolean) {
        val keys = HashSet(foldedKeys())
        if (folded) keys.add(key) else keys.remove(key)
        settings.setString(FOLDED_KEY, keys.joinToString("\n"))
    }

    override fun stop(context: Context) {
        // Rows go back where they were, and headers lose their arrow and tap.
        for (section in ArrayList(sections.keys)) {
            val group = section.parent as? ViewGroup ?: continue
            var at = group.indexOfChild(section)
            group.removeView(section)
            while (section.childCount > 0) {
                val row = section.getChildAt(0)
                val params = row.layoutParams
                section.removeViewAt(0)
                group.addView(row, at++, params)
            }
        }
        sections.clear()
        for ((header, addedRipple) in ArrayList(headers.entries)) {
            header.setOnClickListener(null)
            header.isClickable = false
            if (addedRipple) header.background = null
            val current = header.compoundDrawablesRelative
            header.setCompoundDrawablesRelativeWithIntrinsicBounds(current[0], current[1], null, current[3])
        }
        headers.clear()
    }

    private companion object {
        /** The folded sections' keys, one a line. */
        const val FOLDED_KEY = "collapsibleSettingsFolded"
    }
}
