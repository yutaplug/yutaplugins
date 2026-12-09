package com.github.yutaplug.fixes.emojisections

import android.content.Context
import android.view.MotionEvent
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import androidx.recyclerview.widget.RecyclerView
import com.discord.utilities.mg_recycler.MGRecyclerDataPayload
import com.discord.utilities.views.StickyHeaderItemDecoration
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
        // Discord draws the top section's header over the list and swallows taps on it (`blockClicks`), so the header
        // pinned at the top, always Frequently Used when the picker opens, never got the tap. A tap there toggles the
        // section whose header is pinned.
        val blocker = Class.forName("com.discord.utilities.views.StickyHeaderItemDecoration\$blockClicks\$1")
        patcher.patch(
            blocker.getDeclaredMethod("onInterceptTouchEvent", RecyclerView::class.java, MotionEvent::class.java),
            PreHook { call ->
                val event = call.args[1] as MotionEvent
                if (event.actionMasked != MotionEvent.ACTION_UP) return@PreHook
                val recycler = call.args[0] as RecyclerView
                val adapter = recycler.adapter as? WidgetEmojiAdapter ?: return@PreHook
                try {
                    val key = pinnedTap(call.thisObject, recycler, adapter, event) ?: return@PreHook
                    toggle(key)
                    call.result = true
                } catch (e: Throwable) {
                    logger.error("Couldn't toggle the pinned emoji section", e)
                }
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

    /**
     * The section whose pinned header [event] (a finger lifting) tapped, or null when it was a scroll or below the
     * pinned header. [blocker] is Discord's touch listener; its decoration keeps where the finger went down.
     */
    private fun pinnedTap(blocker: Any, recycler: RecyclerView, adapter: WidgetEmojiAdapter, event: MotionEvent): String? {
        val decoration = blocker.javaClass.getField("this\$0").get(blocker) as StickyHeaderItemDecoration
        if (event.y > pinnedBottom.getFloat(decoration)) return null
        val downX = downXField.get(decoration) as Float? ?: return null
        val downY = downYField.get(decoration) as Float? ?: return null
        val slop = ThemeUi.dp(recycler.context, 8)
        if (Math.abs(event.rawX - downX) >= slop || Math.abs(event.rawY - downY) >= slop) return null
        val first = recycler.getChildAt(0) ?: return null
        val position = recycler.getChildAdapterPosition(first)
        if (position == RecyclerView.NO_POSITION) return null
        val headerAt = adapter.getHeaderPositionForItem(position) ?: return null
        val key = sectionKey(adapter.getItem(headerAt)) ?: return null
        // Discord's listener would have forgotten the press here too.
        downXField.set(decoration, null)
        downYField.set(decoration, null)
        return key
    }

    private val pinnedBottom by lazy { decorationField("stickyHeaderBottom") }
    private val downXField by lazy { decorationField("actionDownRawX") }
    private val downYField by lazy { decorationField("actionDownRawY") }

    private fun decorationField(name: String) =
        StickyHeaderItemDecoration::class.java.getDeclaredField(name).apply { isAccessible = true }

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
        if (arrow != null) {
            // The icon is 24dp, taller than the 12sp line: at that size it made the header taller, and with the text
            // at the top of the taller row the arrow sat low. Sized to the line instead, so the header keeps Discord's
            // height, then moved from the line's middle (descender space included) to the capitals' middle.
            val metrics = header.paint.fontMetrics
            val top = if (header.includeFontPadding) metrics.top else metrics.ascent
            val bottom = if (header.includeFontPadding) metrics.bottom else metrics.descent
            val size = Math.round(bottom - top)
            val shift = Math.round(-capHeight(header) / 2f - (top + bottom) / 2f)
            arrow.setBounds(0, shift, size, size + shift)
        }
        header.setCompoundDrawablesRelative(arrow, null, null, null)
    }

    /** How tall the header font's capital letters are, measured once (every header uses the same font). */
    private var capHeightCache = 0f

    private fun capHeight(header: TextView): Float {
        if (capHeightCache == 0f) {
            val bounds = android.graphics.Rect()
            header.paint.getTextBounds("H", 0, 1, bounds)
            capHeightCache = bounds.height().toFloat()
        }
        return capHeightCache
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
