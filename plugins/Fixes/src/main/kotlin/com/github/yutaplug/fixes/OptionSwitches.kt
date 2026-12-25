package com.github.yutaplug.fixes

import android.content.Context
import android.view.ViewGroup
import com.discord.views.CheckedSetting

/**
 * The switches of [fix]'s options on one page or sheet. [listen] sets what a switch does when it's flipped, and isn't
 * called for one that's greyed out ([Fix.blockedReason]). An option can block another one, so call [refresh] after a
 * change.
 */
internal class OptionSwitches(
    private val context: Context,
    private val fix: Fix,
    private val listen: (CheckedSetting, FixOption, OptionSwitches) -> Unit,
) {
    private class Entry(val option: FixOption, var row: CheckedSetting, var blocked: String?)

    private val entries = ArrayList<Entry>()

    /** A new row for [option], to be added by the caller. */
    fun add(option: FixOption): CheckedSetting {
        val row = make(option)
        entries.add(Entry(option, row, fix.blockedReason(option)))
        return row
    }

    /** Makes the rows again that are greyed out now, or no longer are: Discord's disabled look can't be taken back. */
    fun refresh() {
        for (entry in entries) {
            val blocked = fix.blockedReason(entry.option)
            if (blocked == entry.blocked) continue
            val old = entry.row
            val parent = old.parent as? ViewGroup ?: continue
            val place = parent.indexOfChild(old)
            val row = make(entry.option)
            parent.removeViewAt(place)
            parent.addView(row, place, old.layoutParams)
            entry.row = row
            entry.blocked = blocked
        }
    }

    private fun make(option: FixOption): CheckedSetting {
        val row = FixOptionsPage.makeSwitch(context, fix, option)
        if (fix.blockedReason(option) == null) listen(row, option, this)
        return row
    }
}
