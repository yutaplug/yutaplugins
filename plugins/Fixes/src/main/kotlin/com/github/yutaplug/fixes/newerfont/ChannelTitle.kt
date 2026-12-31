package com.github.yutaplug.fixes.newerfont

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.TextView
import com.discord.utilities.font.FontUtils
import com.github.yutaplug.fixes.ThemeUi
import java.util.Collections
import java.util.WeakHashMap

/**
 * The name in the bar above a chat, as in Discord 205: gg sans Bold at 16dp. 126.21 has the much wider Ginto at 18dp
 * there, which cuts more names off. Discord sets neither again once the bar is made.
 */
internal class ChannelTitle(private val fonts: GgSans, private val wanted: () -> Boolean) {
    /** The bars' names seen so far, to change them right away with the option. Weak, they belong to their screens. */
    private val seen: MutableSet<TextView> = Collections.newSetFromMap(WeakHashMap())
    private val changed: MutableSet<TextView> = Collections.newSetFromMap(WeakHashMap())

    /** Runs each time Discord sets the bar up, and does nothing when the name already is as it should be. */
    fun dress(title: TextView) {
        seen.add(title)
        if (wanted()) {
            if (title in changed) return
            // Another font for normal text (a theme's, or the system's) keeps its names too.
            if (font(title.context, "font_primary_normal") !== fonts.get(GgSans.Weight.MEDIUM)) return
            set(title, font(title.context, "font_primary_bold") ?: return, NEWER_DP)
            changed.add(title)
        } else if (title in changed) {
            putBack(title)
        }
    }

    fun refresh() {
        for (title in ArrayList(seen)) dress(title)
    }

    fun stop() {
        for (title in ArrayList(changed)) putBack(title)
        seen.clear()
    }

    private fun putBack(title: TextView) {
        set(title, font(title.context, "font_display_bold") ?: return, DISCORD_DP)
        changed.remove(title)
    }

    private fun set(title: TextView, font: Typeface, dp: Float) {
        title.typeface = font
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, dp)
    }

    private fun font(context: Context, name: String) =
        FontUtils.INSTANCE.getThemedFont(context, ThemeUi.resourceId(name, "attr"))

    private companion object {
        const val NEWER_DP = 16f
        const val DISCORD_DP = 18f
    }
}
