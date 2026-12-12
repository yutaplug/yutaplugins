package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Space
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.channellist.ChannelListParts
import java.util.WeakHashMap

/**
 * Less space in the channel list, set apart for categories and for channels: each row's own space above and below
 * (Discord's padding and margins in `widget_channels_list_item_category` and the channel rows) is scaled down. Applied
 * every time a row is drawn, from the row's original spacing, so changing a choice shows at once. Threads follow the
 * channels' choice.
 */
internal class ChannelSpacingFix :
    Fix(
        "channelSpacing",
        "Channel list spacing",
        "Less space between categories and between channels in the channel list, set separately.",
    ) {
    private val categoryChoice = spacing("channelSpacingCategories", "Space between categories")
    private val channelChoice = spacing("channelSpacingChannels", "Space between channels")

    override val fixChoices get() = listOf(categoryChoice, channelChoice)

    /** Each row's spacing as Discord made it: top padding, bottom padding, top margin, bottom margin. */
    private val original = WeakHashMap<View, IntArray>()

    /** Each gap's height as Discord made it (the space under a thread row). */
    private val heights = WeakHashMap<View, Int>()

    private val threadContentId by lazy { Utils.getResId("channels_item_thread_content", "id") }

    override fun start(context: Context) {
        ChannelListParts.watchList(patcher)
        val rows = listOf(
            WidgetChannelsListAdapter.ItemChannelCategory::class.java to categoryChoice,
            WidgetChannelsListAdapter.ItemChannelText::class.java to channelChoice,
            WidgetChannelsListAdapter.ItemChannelVoice::class.java to channelChoice,
            WidgetChannelsListAdapter.ItemChannelStageVoice::class.java to channelChoice,
        )
        for ((holder, choice) in rows) {
            patcher.patch(
                holder.getDeclaredMethod("onConfigure", Int::class.javaPrimitiveType, ChannelListItem::class.java),
                Hook { call ->
                    val row = (call.thisObject as androidx.recyclerview.widget.RecyclerView.ViewHolder).itemView
                    scale(row, percentOf(choice))
                },
            )
        }
        // Thread rows keep their space inside: their content's padding and a gap under it. Their connecting line is
        // as tall as the row, so it stays joined.
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelThread::class.java.getDeclaredMethod(
                "onConfigure",
                Int::class.javaPrimitiveType,
                ChannelListItem::class.java,
            ),
            Hook { call ->
                val row = (call.thisObject as androidx.recyclerview.widget.RecyclerView.ViewHolder).itemView as? ViewGroup
                    ?: return@Hook
                val percent = percentOf(channelChoice)
                row.findViewById<View>(threadContentId)?.let { scale(it, percent) }
                var index = 0
                while (index < row.childCount) {
                    val child = row.getChildAt(index++)
                    if (child is Space) scaleHeight(child, percent)
                }
            },
        )
        ChannelListParts.refreshList()
    }

    override fun stop(context: Context) {
        // Rows on screen get their own spacing back; the list redraws them.
        for ((row, spacing) in ArrayList(original.entries)) restore(row, spacing)
        original.clear()
        for ((gap, height) in ArrayList(heights.entries)) {
            gap.layoutParams?.let {
                it.height = height
                gap.layoutParams = it
            }
        }
        heights.clear()
        ChannelListParts.refreshList()
    }

    /** Applied as rows are drawn: the list is drawn again instead of restarting the fix. */
    override fun onChoiceChanged(choice: FixChoice) {
        ChannelListParts.refreshList()
    }

    private fun percentOf(choice: FixChoice): Int = choiceOf(choice).toIntOrNull() ?: 100

    private fun scale(row: View, percent: Int) {
        val params = row.layoutParams as? ViewGroup.MarginLayoutParams
        val spacing = original.getOrPut(row) {
            intArrayOf(row.paddingTop, row.paddingBottom, params?.topMargin ?: 0, params?.bottomMargin ?: 0)
        }
        val top = spacing[0] * percent / 100
        val bottom = spacing[1] * percent / 100
        if (row.paddingTop != top || row.paddingBottom != bottom) row.setPadding(row.paddingLeft, top, row.paddingRight, bottom)
        if (params != null) {
            val marginTop = spacing[2] * percent / 100
            val marginBottom = spacing[3] * percent / 100
            if (params.topMargin != marginTop || params.bottomMargin != marginBottom) {
                params.topMargin = marginTop
                params.bottomMargin = marginBottom
                row.layoutParams = params
            }
        }
    }

    /** A gap's height, scaled from Discord's. */
    private fun scaleHeight(gap: View, percent: Int) {
        val params = gap.layoutParams ?: return
        val own = heights.getOrPut(gap) { params.height }
        val height = own * percent / 100
        if (params.height != height) {
            params.height = height
            gap.layoutParams = params
        }
    }

    private fun restore(row: View, spacing: IntArray) {
        row.setPadding(row.paddingLeft, spacing[0], row.paddingRight, spacing[1])
        (row.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
            it.topMargin = spacing[2]
            it.bottomMargin = spacing[3]
            row.layoutParams = it
        }
    }

    private companion object {
        fun spacing(key: String, title: String) = FixChoice(
            key,
            title,
            "How much of Discord's own space to keep above and below each one.",
            listOf("Default" to "100", "Three quarters" to "75", "Half" to "50", "A quarter" to "25", "None" to "0"),
            "50",
        )
    }
}
