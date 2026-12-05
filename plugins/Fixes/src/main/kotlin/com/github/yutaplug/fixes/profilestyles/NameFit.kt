package com.github.yutaplug.fixes.profilestyles

import android.text.Layout
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Utils
import com.github.yutaplug.fixes.ThemeUi

/**
 * "Full names in chat": a name above a message that doesn't fit next to what follows it (Aliucord's server tag, the
 * role icon, the bot tag, the time) gets the whole line, wrapping onto a second one if it needs to, and what
 * followed it moves to the line under it. Names that fit are left as Discord lays them out.
 *
 * The header is one horizontal chain, so the name only ever had the space left of the others: wrapping in place
 * broke it into short lines, and shrinking it still cut long names off. Here the chain is split after the name by
 * changing the views' own constraints (never with a `ConstraintSet`, which throws on views without an id), found by
 * following the chain from the name, so views other plugins put into it (like Aliucord's server tag) move too.
 * Every changed value is saved first and put back when the row shows a name that fits.
 *
 * One per header, kept as the name's tag and listening to the header's layout (the views hold it, never the other way
 * round). Whether a name fits is worked out from the widths of its text and of the views in its line, the same in
 * both layouts, so a row never flips back and forth.
 */
internal class NameFit private constructor(private val name: TextView) : View.OnLayoutChangeListener {
    /** One view's constraints as they were before the split, to put back. */
    private class Saved(val view: View, params: ConstraintLayout.LayoutParams) {
        val startToEnd = params.startToEnd
        val startToStart = params.startToStart
        val endToStart = params.endToStart
        val endToEnd = params.endToEnd
        val topToTop = params.topToTop
        val topToBottom = params.topToBottom
        val bottomToBottom = params.bottomToBottom
        val baselineToBaseline = params.baselineToBaseline
        val marginStart = params.marginStart
        val topMargin = params.topMargin
        val height = params.height
        val chainStyle = params.horizontalChainStyle
        val bias = params.horizontalBias

        fun restore() {
            val params = view.layoutParams as? ConstraintLayout.LayoutParams ?: return
            params.startToEnd = startToEnd
            params.startToStart = startToStart
            params.endToStart = endToStart
            params.endToEnd = endToEnd
            params.topToTop = topToTop
            params.topToBottom = topToBottom
            params.bottomToBottom = bottomToBottom
            params.baselineToBaseline = baselineToBaseline
            params.marginStart = marginStart
            params.topMargin = topMargin
            params.height = height
            params.horizontalChainStyle = chainStyle
            params.horizontalBias = bias
            view.layoutParams = params
        }
    }

    private var enabled = false

    /** While split: every changed view's constraints from before, the name's first. Empty when not split. */
    private val saved = ArrayList<Saved>()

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
        if (wantedChange() == null) return
        // Not from inside the layout pass: a layout asked for while the list lays out its rows is dropped, which
        // left the name wrapped in its old one-line space with the tags not moved.
        checkPosted = true
        name.post(check)
    }

    private var checkPosted = false

    private val check = Runnable {
        checkPosted = false
        if (!enabled) return@Runnable
        val header = name.parent as? ConstraintLayout ?: return@Runnable
        when (wantedChange()) {
            true -> split(header)
            false -> join()
            null -> {}
        }
    }

    /** True to split the line, false to put it back together, null to leave it. */
    private fun wantedChange(): Boolean? {
        val header = name.parent as? ConstraintLayout ?: return null
        val room = header.width - header.paddingLeft - header.paddingRight
        if (room <= 0) return null
        val split = saved.isNotEmpty()
        val fits = neededWidth(header) <= room
        return if (fits && split) false else if (!fits && !split) true else null
    }

    /** The views after the name in its line, following the chain; while split, the ones moved to the second line. */
    private fun following(header: ConstraintLayout): List<View> {
        if (saved.isNotEmpty()) {
            val moved = ArrayList<View>(saved.size)
            var i = 1
            while (i < saved.size) moved.add(saved[i++].view)
            return moved
        }
        val found = ArrayList<View>()
        var current: View = name
        while (found.size < MAX_CHAIN) {
            val next = nextInChain(header, current) ?: break
            found.add(next)
            current = next
        }
        return found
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

    /** The width the name's line needs in Discord's own layout: the views before the name, the name, and after it. */
    private fun neededWidth(header: ConstraintLayout): Float {
        var total = Layout.getDesiredWidth(name.text, name.paint) + name.totalPaddingLeft + name.totalPaddingRight
        val nameParams = name.layoutParams as? ViewGroup.MarginLayoutParams
        if (nameParams != null) total += nameParams.marginStart + nameParams.marginEnd
        // The timeout icon before the name.
        header.findViewById<View>(mutedId)?.let { total += widthWithMargins(it, null) }
        val moved = saved.isNotEmpty()
        for (view in following(header)) {
            val savedStart = if (moved) saved.firstOrNull { it.view === view }?.marginStart else null
            total += widthWithMargins(view, savedStart)
        }
        return total
    }

    private fun widthWithMargins(view: View, startMargin: Int?): Int {
        if (view.visibility == View.GONE) return 0
        val params = view.layoutParams as? ViewGroup.MarginLayoutParams
        return view.width + (startMargin ?: params?.marginStart ?: 0) + (params?.marginEnd ?: 0)
    }

    private fun split(header: ConstraintLayout) {
        val after = following(header)
        if (after.isEmpty()) return
        val nameParams = name.layoutParams as? ConstraintLayout.LayoutParams ?: return
        val unset = ConstraintLayout.LayoutParams.UNSET
        val parent = ConstraintLayout.LayoutParams.PARENT_ID
        val gap = ThemeUi.dp(name.context, 2)

        saved.add(Saved(name, nameParams))
        nameParams.endToStart = unset
        nameParams.endToEnd = parent
        name.layoutParams = nameParams
        name.setSingleLine(false)
        name.maxLines = 2
        name.ellipsize = TextUtils.TruncateAt.END

        for ((index, view) in after.withIndex()) {
            val params = view.layoutParams as? ConstraintLayout.LayoutParams ?: continue
            saved.add(Saved(view, params))
            if (index == 0) {
                // It starts the second line's chain now, packed to the start like the first line's.
                params.startToEnd = unset
                params.startToStart = parent
                params.marginStart = 0
                params.horizontalChainStyle = ConstraintLayout.LayoutParams.CHAIN_PACKED
                params.horizontalBias = 0f
            }
            when {
                // Lined up with the name's text (the time): now centered on the second line.
                params.baselineToBaseline == name.id -> {
                    params.baselineToBaseline = unset
                    params.topToBottom = name.id
                    params.bottomToBottom = parent
                    params.topMargin = gap
                }
                // Centered on the line (Aliucord's server tag), or kept at its bottom (the role icon): now below
                // the name. A view as tall as the header would cover both lines, so it takes the second one only.
                params.topToTop == parent || (params.topToTop == unset && params.topToBottom == unset && params.bottomToBottom == parent) -> {
                    params.topToTop = unset
                    params.topToBottom = name.id
                    params.bottomToBottom = parent
                    params.topMargin = gap
                    if (params.height == ViewGroup.LayoutParams.MATCH_PARENT) params.height = 0
                }
                // Lined up with another view in the line (the bot tag, with the role icon): follows it down.
            }
            view.layoutParams = params
        }
    }

    private fun join() {
        // In reverse, so the name (first) is the last one put back.
        var i = saved.size - 1
        while (i >= 0) saved[i--].restore()
        saved.clear()
        name.setSingleLine(true)
        name.ellipsize = TextUtils.TruncateAt.END
    }

    companion object {
        /** A guard against a chain that loops back; the header has five views in its line. */
        private const val MAX_CHAIN = 10

        private val mutedId by lazy { Utils.getResId("chat_list_adapter_item_communication_disabled_icon", "id") }

        /** After a name was set: lays it out to show in full when [fit], otherwise puts Discord's layout back. */
        fun apply(name: TextView, fit: Boolean) {
            val key = TagKeys.nameFit
            if (key == 0) return
            var fitter = name.getTag(key) as? NameFit
            if (fitter == null) {
                if (!fit || name.parent !is ConstraintLayout) return
                fitter = NameFit(name)
                name.setTag(key, fitter)
                // On the header, not the name: the header calls it once all its views are laid out, so the time and
                // tags have their new widths. The name is laid out before them, and other plugins (Pronouns in
                // chat, Timezones) make the time much longer, so deciding there used the old, shorter width.
                (name.parent as ViewGroup).addOnLayoutChangeListener(fitter)
            }
            fitter.enabled = fit
            // Off: back to Discord's layout. On: checked again at the next layout, with this row's name.
            if (!fit && fitter.saved.isNotEmpty()) fitter.join()
        }
    }
}
