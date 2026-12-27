package com.github.yutaplug.fixes

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.ViewCompat

/**
 * Something that stays at the bottom of one of Discord's sheets, under what scrolls.
 *
 * Discord leaves room for the phone's navigation buttons inside of the sheet's own view, which is what scrolls. A
 * footer under that view ended up behind the buttons, so here that room comes after the footer instead.
 */
internal object SheetFooter {
    /**
     * Puts [footer] under [root], the sheet's own view, once that's in its dialog. Returns the view both are in, or null
     * when the sheet isn't built as expected.
     */
    fun attach(root: View, footer: View, place: LinearLayout.LayoutParams): LinearLayout? {
        val container = root.parent as? ViewGroup ?: return null
        val index = container.indexOfChild(root)
        val params = root.layoutParams
        container.removeView(root)
        val column = LinearLayout(root.context)
        column.orientation = LinearLayout.VERTICAL
        // The sheet's color goes on behind the footer and the navigation buttons.
        val back = root.background
        root.background = null
        column.background = back
        root.setPadding(0, 0, 0, 0)
        column.addView(
            root,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        column.addView(footer, place)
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
