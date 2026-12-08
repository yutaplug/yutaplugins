package com.github.yutaplug.fixes.emojisections

import android.content.Context
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.utilities.mg_recycler.MGRecyclerDataPayload
import com.discord.widgets.chat.input.emoji.EmojiCategoryItem
import com.discord.widgets.chat.input.emoji.EmojiPickerViewModel
import com.discord.widgets.chat.input.emoji.WidgetEmojiAdapter
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * Sections of the emoji picker (each server's emojis, Favorites, Frequently Used and the emoji categories) collapse
 * when their header is tapped, like newer Discord, and stay collapsed across restarts.
 *
 * The picker builds one flat list of headers and emojis, plus the category rail's items, each knowing the range of
 * list positions it jumps to. Collapsing happens where that list becomes the view state ([EmojiPickerViewModel]'s
 * `ViewState.Results`): a collapsed section keeps only its header, and every range is moved to the shortened list.
 * Searching shows everything, so a match is never hidden.
 */
internal class EmojiSectionsFix :
    Fix(
        "CollapsibleEmojiSections",
        "Collapsible emoji sections",
        "Tap a server's name (or a category's, like Favorites) in the emoji picker to collapse its emojis, and tap " +
            "it again to open them, like newer Discord. Collapsed sections stay collapsed after a restart.",
    ) {
    /** Collapsed sections, as [sectionKey]s. Only touched on the main thread, where the picker builds its state. */
    private val collapsed = HashSet<String>()

    /** Each open picker's last store state, to build its list again when a section is toggled. */
    private val lastStates = WeakHashMap<EmojiPickerViewModel, Any>()

    /** Headers this gave an arrow, and whether it showed collapsed, so a rebind changes nothing when nothing did. */
    private val arrows = WeakHashMap<TextView, Boolean>()

    override fun start(context: Context) {
        collapsed.clear()
        for (key in settings.getString(COLLAPSED_KEY, "").split(SEPARATOR)) if (key.isNotEmpty()) collapsed.add(key)

        patcher.patch(
            EmojiPickerViewModel::class.java.declaredMethods.first { it.name == "handleStoreState" },
            PreHook { call -> lastStates[call.thisObject as EmojiPickerViewModel] = call.args[0] },
        )
        patcher.patch(
            EmojiPickerViewModel.ViewState.Results::class.java
                .getDeclaredConstructor(String::class.java, List::class.java, List::class.java),
            PreHook { call ->
                if (collapsed.isEmpty() || (call.args[0] as String).isNotEmpty()) return@PreHook
                try {
                    @Suppress("UNCHECKED_CAST")
                    collapse(call.args[1] as List<MGRecyclerDataPayload>, call.args[2] as List<EmojiCategoryItem>)?.let {
                        call.args[1] = it.first
                        call.args[2] = it.second
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't collapse emoji sections", e)
                }
            },
        )
        patcher.patch(
            WidgetEmojiAdapter.HeaderViewHolder::class.java
                .getDeclaredMethod("onConfigure", Int::class.javaPrimitiveType, MGRecyclerDataPayload::class.java),
            Hook { call ->
                val header = (call.thisObject as WidgetEmojiAdapter.HeaderViewHolder).itemView as? TextView ?: return@Hook
                showArrow(header, sectionKey(call.args[1] as MGRecyclerDataPayload))
            },
        )
    }

    override fun stop(context: Context) {
        for (header in ArrayList(arrows.keys)) {
            header.setCompoundDrawablesRelative(null, null, null, null)
            header.setOnClickListener(null)
            header.isClickable = false
        }
        arrows.clear()
        // The lists come back whole: the collapsing hook is gone by the time these run.
        rebuildPickers()
        lastStates.clear()
    }

    /** The section a header starts, or null for one that can't collapse (Discord's "available with Nitro"). */
    private fun sectionKey(item: MGRecyclerDataPayload): String? = when (item) {
        is WidgetEmojiAdapter.HeaderItem.GuildHeaderItem -> "g" + item.key
        is WidgetEmojiAdapter.HeaderItem.StandardHeaderItem -> "c" + item.key
        else -> null
    }

    /**
     * [items] without the emojis of collapsed sections, and [categories] with their ranges moved to match; null when
     * nothing is collapsed here.
     */
    private fun collapse(
        items: List<MGRecyclerDataPayload>,
        categories: List<EmojiCategoryItem>,
    ): Pair<List<MGRecyclerDataPayload>, List<EmojiCategoryItem>>? {
        val kept = ArrayList<MGRecyclerDataPayload>(items.size)
        // Where each old position lands in the new list; one more for the end of the last range.
        val moved = IntArray(items.size + 1)
        var hiding = false
        var i = 0
        while (i < items.size) {
            val item = items[i]
            moved[i] = kept.size
            if (item is WidgetEmojiAdapter.HeaderItem) {
                val key = sectionKey(item)
                hiding = key != null && collapsed.contains(key)
                kept.add(item)
            } else if (!(hiding && item is WidgetEmojiAdapter.EmojiItem)) {
                kept.add(item)
            }
            i++
        }
        moved[items.size] = kept.size
        if (kept.size == items.size) return null

        val ranges = ArrayList<EmojiCategoryItem>(categories.size)
        for (category in categories) {
            val range = category.categoryRange
            val start = range.first.toInt()
            val end = range.second.toInt()
            if (start < 0 || end > items.size || start > end) {
                ranges.add(category)
                continue
            }
            val newRange = kotlin.Pair(moved[start], moved[end])
            ranges.add(
                when (category) {
                    is EmojiCategoryItem.GuildItem -> category.copy(category.guild, newRange, category.isSelected)
                    is EmojiCategoryItem.StandardItem -> category.copy(category.emojiCategory, newRange, category.isSelected)
                    else -> category
                },
            )
        }
        return Pair(kept, ranges)
    }

    /** A chevron before the header's name (down when open, right when collapsed) that toggles it, or none. */
    private fun showArrow(header: TextView, key: String?) {
        if (key == null) {
            if (arrows.remove(header) != null) {
                header.setCompoundDrawablesRelative(null, null, null, null)
                header.setOnClickListener(null)
                header.isClickable = false
            }
            return
        }
        val isCollapsed = collapsed.contains(key)
        header.setOnClickListener { toggle(key) }
        if (arrows[header] == isCollapsed) return
        arrows[header] = isCollapsed
        val name = if (isCollapsed) "ic_chevron_right_grey_12dp" else "ic_chevron_down_grey_12dp"
        val id = Utils.getResId(name, "drawable")
        val arrow = if (id == 0) null else ContextCompat.getDrawable(header.context, id)?.mutate()
        // The header's own text color, like channel categories tint their arrow.
        arrow?.setTint(header.currentTextColor)
        header.compoundDrawablePadding = ThemeUi.dp(header.context, 4)
        header.setCompoundDrawablesRelativeWithIntrinsicBounds(arrow, null, null, null)
    }

    private fun toggle(key: String) {
        if (!collapsed.remove(key)) collapsed.add(key)
        settings.setString(COLLAPSED_KEY, collapsed.joinToString(SEPARATOR))
        rebuildPickers()
    }

    /**
     * Open pickers build their lists again from their last store state. On the main thread, where Discord runs it
     * (its store updates are observed on the UI thread), since its view state goes straight to views.
     */
    private fun rebuildPickers() {
        val pickers = HashMap(lastStates)
        if (pickers.isEmpty()) return
        val handle = EmojiPickerViewModel::class.java.declaredMethods.first { it.name == "handleStoreState" }
            .apply { isAccessible = true }
        Utils.mainThread.post {
            for ((model, state) in pickers) {
                try {
                    handle.invoke(model, state)
                } catch (e: Throwable) {
                    logger.error("Couldn't refresh the emoji picker", e)
                }
            }
        }
    }

    private companion object {
        const val COLLAPSED_KEY = "emojiSectionsCollapsed"
        const val SEPARATOR = ","
    }
}
