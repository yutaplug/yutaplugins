package com.github.yutaplug.fixes.profilestyles

import android.text.Layout
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Utils

/**
 * "Full names in chat": a name above a message that doesn't fit next to what follows it (Aliucord's server tag, the
 * role icon, the bot tag, the time) is drawn a little smaller, down to [MIN_SCALE] of its size, so it fits on its
 * line instead of ending in "...". Everything stays on one line; a name too long even at the smallest size still
 * ends in "...". Names that fit keep Discord's size.
 *
 * The header is one horizontal chain, so the name has the space its line leaves after the views around it (found
 * by following the chain from the name, so views other plugins put into it, like Aliucord's server tag, count too).
 * The size is worked out from the name's width at its normal size, so resizing it never changes the answer and a row
 * doesn't flip back and forth.
 *
 * One per name, kept as the name's tag and listening to the header's layout (the views hold it, never the other way
 * round).
 */
internal class NameFit private constructor(private val name: TextView) : View.OnLayoutChangeListener {
    /** Discord's size for the name, in pixels; what it's shrunk from and given back. */
    private val normalSize = name.textSize

    private var enabled = false

    /** Measures the name at its normal size; main thread only. */
    private val measure = TextPaint()

    override fun onLayoutChange(
        v: View,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        oldLeft: Int,
        oldTop: Int,
        oldRight: Int,
        oldBottom: Int,
    ) {
        if (!enabled || checkPosted) return
        if (wantedSize() == name.textSize) return
        // Not from inside the layout pass: a layout asked for while the list lays out its rows can be dropped.
        checkPosted = true
        name.post(check)
    }

    private var checkPosted = false

    private val check = Runnable {
        checkPosted = false
        if (!enabled) return@Runnable
        val size = wantedSize()
        if (size != name.textSize) name.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
    }

    /** The name's size for its line: normal when it fits, else as small as it needs, but no smaller than the minimum. */
    private fun wantedSize(): Float {
        val header = name.parent as? ConstraintLayout ?: return normalSize
        val line = header.width - header.paddingLeft - header.paddingRight
        if (line <= 0) return name.textSize
        var others = 0
        header.findViewById<View>(mutedId)?.let { others += widthWithMargins(it) }
        var current: View = name
        var steps = 0
        while (steps++ < MAX_CHAIN) {
            val next = nextInChain(header, current) ?: break
            others += widthWithMargins(next)
            current = next
        }
        val params = name.layoutParams as? ViewGroup.MarginLayoutParams
        val room = line - others - name.totalPaddingLeft - name.totalPaddingRight -
            (params?.marginStart ?: 0) - (params?.marginEnd ?: 0)
        if (room <= 0) return normalSize
        measure.set(name.paint)
        measure.textSize = normalSize
        val needed = Layout.getDesiredWidth(name.text, measure)
        if (needed <= room) return normalSize
        // A hair under the exact fit: widths don't scale exactly with the size (hinting, rounding).
        val scale = Math.max(MIN_SCALE, room / needed * 0.98f)
        return normalSize * scale
    }

    private fun nextInChain(header: ConstraintLayout, view: View): View? {
        val id = view.id
        if (id == View.NO_ID) return null
        var i = 0
        while (i < header.childCount) {
            val child = header.getChildAt(i++)
            val params = child.layoutParams as? ConstraintLayout.LayoutParams ?: continue
            if (params.startToEnd == id) return child
        }
        return null
    }

    private fun widthWithMargins(view: View): Int {
        if (view.visibility == View.GONE) return 0
        val params = view.layoutParams as? ViewGroup.MarginLayoutParams
        return view.width + (params?.marginStart ?: 0) + (params?.marginEnd ?: 0)
    }

    private fun giveBack() {
        if (name.textSize != normalSize) name.setTextSize(TypedValue.COMPLEX_UNIT_PX, normalSize)
    }

    companion object {
        /** The smallest a name is drawn, next to its normal size. */
        private const val MIN_SCALE = 0.8f

        /** A guard against a chain that loops back; the header has five views in its line. */
        private const val MAX_CHAIN = 10

        private val mutedId by lazy { Utils.getResId("chat_list_adapter_item_communication_disabled_icon", "id") }

        /** After a name was set: sizes it to fit its line when [fit], otherwise gives it Discord's size back. */
        fun apply(name: TextView, fit: Boolean) {
            val key = TagKeys.nameFit
            if (key == 0) return
            var fitter = name.getTag(key) as? NameFit
            if (fitter == null) {
                if (!fit || name.parent !is ConstraintLayout) return
                fitter = NameFit(name)
                name.setTag(key, fitter)
                // On the header, not the name: the header calls it once all its views are laid out, so the time and
                // tags have their new widths (other plugins, like Pronouns in chat and Timezones, make the time much
                // longer).
                (name.parent as ViewGroup).addOnLayoutChangeListener(fitter)
            }
            fitter.enabled = fit
            if (!fit) {
                fitter.giveBack()
                return
            }
            // This row's name, checked at the next layout; a reused row starts from the normal size.
            if (!fitter.checkPosted) {
                fitter.checkPosted = true
                name.post(fitter.check)
            }
        }
    }
}
