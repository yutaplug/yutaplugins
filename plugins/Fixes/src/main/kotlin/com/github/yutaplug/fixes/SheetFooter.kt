package com.github.yutaplug.fixes

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.ViewCompat

/**
 * Something that stays at the bottom or top of one of Discord's sheets, next to what scrolls.
 *
 * Discord leaves room for the phone's navigation buttons inside of the sheet's own view, which is what scrolls. A
 * footer under that view ended up behind the buttons, so here that room comes after the footer instead. The same goes
 * for a header and the status bar.
 */
internal object SheetFooter {
    /**
     * Puts [footer] under [root], the sheet's own view, once that's in its dialog. Returns the view both are in, or null
     * when the sheet isn't built as expected.
     */
    fun attach(root: View, footer: View, place: LinearLayout.LayoutParams): LinearLayout? =
        wrap(root)?.apply { addView(footer, place) }

    /** The same with a [header] above [root]. */
    fun attachHeader(root: View, header: View, place: LinearLayout.LayoutParams): LinearLayout? =
        wrap(root)?.apply { addView(header, 0, place) }

    /** Puts [root] in a column of its own, which keeps clear of the system's bars. */
    private fun wrap(root: View): LinearLayout? {
        val container = root.parent as? ViewGroup ?: return null
        val index = container.indexOfChild(root)
        val params = root.layoutParams
        container.removeView(root)
        val column = LinearLayout(root.context)
        column.orientation = LinearLayout.VERTICAL
        // The sheet's color goes on behind the header, the footer and the navigation buttons.
        val back = root.background
        root.background = null
        column.background = back
        root.setPadding(0, 0, 0, 0)
        column.addView(
            root,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        ViewCompat.setOnApplyWindowInsetsListener(column) { view, insets ->
            // Without the keyboard, which counts as one of the system's bars here.
            val bars = ViewCompat.getRootWindowInsets(view)?.stableInsetBottom ?: insets.systemWindowInsetBottom
            view.setPadding(
                insets.systemWindowInsetLeft,
                insets.systemWindowInsetTop,
                insets.systemWindowInsetRight,
                Math.min(bars, insets.systemWindowInsetBottom),
            )
            insets.consumeSystemWindowInsets()
        }
        container.addView(column, index, params)
        ViewCompat.requestApplyInsets(column)
        return column
    }
}
