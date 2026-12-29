package com.github.yutaplug.fixes.layout

import android.content.Context
import android.text.Layout
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
import androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
import com.aliucord.Utils
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.tabletlayout.DockedPanels
import de.robv.android.xposed.XC_MethodHook
import java.util.WeakHashMap

/**
 * Discord cuts a message's time off at 150dp, which is too short for long formats (CustomTimestamps) and for what other
 * plugins add to it. Here it's as long as it needs to be: next to the name when the whole header fits on one line, else
 * under the name, over as many lines as it takes.
 *
 * The room is worked out from the texts before the row is laid out, so a row never jumps from one look to the other.
 * The time always stays in its header; on its own line, the views next to the name are lined up with the name instead
 * of with the header, which is taller then.
 */
internal class UncappedTimestampsFix :
    Fix(
        "UncappedTimestamps",
        "Full timestamps",
        "Shows a message's whole time next to the name, however long it is, instead of cutting it off. When it " +
            "doesn't fit there, it goes on its own line under the name. Useful with long time formats.",
    ) {
    private val headerId by lazy { Utils.getResId("chat_list_adapter_item_text_header", "id") }
    private val nameId by lazy { Utils.getResId("chat_list_adapter_item_text_name", "id") }
    private val tagId by lazy { Utils.getResId("chat_list_adapter_item_text_tag", "id") }
    private val timeId by lazy { Utils.getResId("chat_list_adapter_item_text_timestamp", "id") }
    private val guidelineId by lazy { Utils.getResId("uikit_guideline_chat", "dimen") }

    /** What was changed in each header. Holds ids only, never views, or the headers would never be freed. */
    private val headers = WeakHashMap<ConstraintLayout, Changes>()

    private class Changes(val maxWidth: Int) {
        var ownLine = false

        /** How the time was placed next to the name. */
        var timeAfter = UNSET
        var timeMargin = 0
        var timeBias = 0f

        /** Views that ended where the time starts. */
        val endedAtTime = ArrayList<Int>()

        /** Views held by the header's bottom, with the height each one had. */
        val onHeaderBottom = LinkedHashMap<Int, Int>()
    }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            // After-hooks run lowest priority first: by now every other one has set the texts, tags and badges.
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    try {
                        place((call.thisObject as WidgetChatListAdapterItemMessage).itemView)
                    } catch (e: Throwable) {
                        logger.error("Couldn't place a message's time", e)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {
        for ((header, changes) in ArrayList(headers.entries).map { it.key to it.value }) {
            val time = header?.findViewById<TextView>(timeId) ?: continue
            if (changes.ownLine) besideName(header, time, changes)
            time.maxWidth = changes.maxWidth
        }
        headers.clear()
    }

    private fun place(row: View) {
        // Rows of messages grouped under the first one have no header, and Compact messages takes the time out of it.
        val header = row.findViewById<View>(headerId) as? ConstraintLayout ?: return
        val time = header.findViewById<View>(timeId) as? TextView ?: return
        if (time.parent !== header || header.findViewById<View>(nameId) == null) return

        val changes = headers[header] ?: Changes(time.maxWidth).also {
            headers[header] = it
            time.maxWidth = Integer.MAX_VALUE
        }
        if (neededWidth(header, changes) > availableWidth(header, row)) {
            underName(header, time, changes)
        } else if (changes.ownLine) {
            besideName(header, time, changes)
        }
    }

    private fun availableWidth(header: View, row: View): Int {
        if (header.width > 0) return header.width
        // Not laid out yet. Messages are as wide as the window, or the chat in the tablet layout.
        val margins = header.layoutParams as ViewGroup.MarginLayoutParams
        val resources = row.resources
        return DockedPanels.chatWidth(resources) - row.paddingLeft - row.paddingRight -
            resources.getDimensionPixelSize(guidelineId) - margins.marginStart - margins.marginEnd
    }

    /** How wide the header's views are next to each other, with nothing cut off. */
    private fun neededWidth(header: ViewGroup, changes: Changes): Int {
        var total = 0
        var i = 0
        while (i < header.childCount) {
            val view = header.getChildAt(i++)
            if (view.visibility == View.GONE) continue
            val params = view.layoutParams as ViewGroup.MarginLayoutParams
            // On its own line the time has no margin, but it would next to the name.
            val start = if (changes.ownLine && view.id == timeId) changes.timeMargin else params.marginStart
            total += start + params.marginEnd + naturalWidth(view, params.width)
        }
        return total
    }

    private fun naturalWidth(view: View, set: Int): Int {
        if (set > 0) return set
        if (view is TextView) {
            val text = Math.ceil(Layout.getDesiredWidth(view.text, view.paint).toDouble()).toInt()
            return text + view.compoundPaddingLeft + view.compoundPaddingRight
        }
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        return view.measuredWidth
    }

    /** Also run for a header that has its time under the name already: a view added since then is lined up too. */
    private fun underName(header: ViewGroup, time: TextView, changes: Changes) {
        var i = 0
        while (i < header.childCount) {
            val view = header.getChildAt(i++)
            if (view === time || view.id == View.NO_ID) continue
            val params = view.layoutParams as ConstraintLayout.LayoutParams
            var changed = false
            if (params.endToStart == timeId) {
                params.endToStart = UNSET
                params.endToEnd = PARENT_ID
                if (view.id !in changes.endedAtTime) changes.endedAtTime.add(view.id)
                changed = true
            }
            // Centered in the header, or only on its bottom like the role icon, which the tag follows.
            if (params.bottomToBottom == PARENT_ID) {
                changes.onHeaderBottom[view.id] = params.height
                params.bottomToBottom = nameId
                // As tall as the name, like it was as tall as the header.
                if (params.height == ViewGroup.LayoutParams.MATCH_PARENT) params.height = 0
                changed = true
            }
            if (changed) view.layoutParams = params
        }
        if (changes.ownLine) return

        val params = time.layoutParams as ConstraintLayout.LayoutParams
        changes.ownLine = true
        changes.timeAfter = params.startToEnd
        changes.timeMargin = params.marginStart
        changes.timeBias = params.horizontalBias
        params.startToEnd = UNSET
        params.startToStart = PARENT_ID
        params.baselineToBaseline = UNSET
        params.topToBottom = nameId
        params.marginStart = 0
        params.horizontalBias = 0f
        // Only as wide as its text, up to the header's width.
        params.constrainedWidth = true
        time.layoutParams = params
        time.setSingleLine(false)
    }

    private fun besideName(header: ViewGroup, time: TextView, changes: Changes) {
        var i = 0
        while (i < header.childCount) {
            val view = header.getChildAt(i++)
            val height = changes.onHeaderBottom[view.id]
            val endedAtTime = view.id in changes.endedAtTime
            if (height == null && !endedAtTime) continue
            val params = view.layoutParams as ConstraintLayout.LayoutParams
            if (height != null) {
                params.bottomToBottom = PARENT_ID
                params.height = height
            }
            if (endedAtTime) {
                params.endToEnd = UNSET
                params.endToStart = timeId
            }
            view.layoutParams = params
        }
        changes.onHeaderBottom.clear()
        changes.endedAtTime.clear()

        val params = time.layoutParams as ConstraintLayout.LayoutParams
        changes.ownLine = false
        // The view it came after can be gone by now, when its plugin or fix was turned off.
        params.startToEnd = if (header.findViewById<View>(changes.timeAfter) != null) changes.timeAfter else tagId
        params.startToStart = UNSET
        params.topToBottom = UNSET
        params.baselineToBaseline = nameId
        params.marginStart = changes.timeMargin
        params.horizontalBias = changes.timeBias
        params.constrainedWidth = false
        params.matchConstraintDefaultWidth = ConstraintLayout.LayoutParams.MATCH_CONSTRAINT_SPREAD
        time.layoutParams = params
        time.setSingleLine(true)
    }
}
