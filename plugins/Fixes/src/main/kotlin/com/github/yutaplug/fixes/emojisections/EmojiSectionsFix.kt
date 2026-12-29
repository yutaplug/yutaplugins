package com.github.yutaplug.fixes.emojisections

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.view.MotionEvent
import android.view.View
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
import com.discord.widgets.chat.input.expression.WidgetExpressionPickerAdapter
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.emojipanel.PanelLook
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
        // The header pinned at the top is a separate view, bound through `bind`, whose call to the final class's
        // `onConfigure` ART may inline past the hook above: it's given its arrow here, where the picker asks for it.
        patcher.patch(
            WidgetExpressionPickerAdapter::class.java.getDeclaredMethod("getAndBindHeaderView", Int::class.javaPrimitiveType),
            Hook { call ->
                val adapter = call.thisObject as? WidgetEmojiAdapter ?: return@Hook
                val header = call.result as? TextView ?: return@Hook
                try {
                    showArrow(header, sectionKey(adapter.getItem(call.args[0] as Int)))
                } catch (e: Throwable) {
                    logger.error("Couldn't give the pinned emoji header its arrow", e)
                }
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
        for (header in ArrayList(headerKeys.keys)) plain(header)
        headerKeys.clear()
        labels.clear()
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

    /** Headers this gave an arrow, and the section each shows. The values are only strings. */
    private val headerKeys = WeakHashMap<TextView, String>()

    /** Labels with their arrow, by state, color and name, so a header bound again reuses its text. */
    private val labels = object : LinkedHashMap<String, CharSequence>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CharSequence>?) = size > 64
    }

    /** One listener for every header: it toggles the section the header shows now. */
    private val onHeaderClick = View.OnClickListener { view -> headerKeys[view as? TextView]?.let { toggle(it) } }

    /**
     * A chevron right after the header's name, like desktop (down when open, right when collapsed), and the header
     * toggles the section; none for a header that can't collapse.
     *
     * The chevron is part of the text ([Chevron]), not a compound drawable: an icon beside the text moves it, and the
     * header pinned at the top, which Discord lays out only now and then, drew its name where it was before the icon
     * came, over the real header's (two "Favorites"), with the icon cut off.
     */
    private fun showArrow(header: TextView, key: String?) {
        if (key == null) {
            if (headerKeys.containsKey(header)) {
                plain(header)
                headerKeys.remove(header)
            }
            return
        }
        if (headerKeys.put(header, key) == null) {
            header.setOnClickListener(onHeaderClick)
            // Discord capitalizes the header with textAllCaps, which drops the chevron's span on older Android: the
            // name is capitalized here instead.
            header.isAllCaps = false
        }
        val isCollapsed = collapsed.contains(key)
        val text = header.text ?: return
        val shown = chevronOf(text)
        if (shown != null && shown.collapsed == isCollapsed) return
        val name = shown?.name ?: text.toString()
        val color = header.currentTextColor
        val label = labels.getOrPut("$isCollapsed|${PanelLook.plainNames}|$color|$name") { label(header, name, isCollapsed, color) }
        header.text = label
    }

    private fun chevronOf(text: CharSequence): Chevron? {
        if (text !is Spanned) return null
        val spans = text.getSpans(0, text.length, Chevron::class.java)
        return if (spans.isEmpty()) null else spans[0]
    }

    /** "NAME" and the chevron after it. */
    private fun label(header: TextView, name: String, isCollapsed: Boolean, color: Int): CharSequence {
        val icon = Utils.getResId(if (isCollapsed) "ic_chevron_right_grey_12dp" else "ic_chevron_down_grey_12dp", "drawable")
            .takeIf { it != 0 }
            ?.let { ContextCompat.getDrawable(header.context, it)?.mutate() }
        val locale = if (Build.VERSION.SDK_INT >= 24) header.textLocale else java.util.Locale.getDefault()
        val upper = if (PanelLook.plainNames) name else name.uppercase(locale)
        if (icon == null) return upper
        // The header's own text color, like channel categories tint their arrow.
        icon.setTint(color)
        val built = SpannableString("$upper ")
        built.setSpan(Chevron(name, isCollapsed, icon, ThemeUi.dp(header.context, 4)), upper.length, upper.length + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return built
    }

    /** Gives a header back as Discord draws it: its name without the chevron, capitalized by Discord. */
    private fun plain(header: TextView) {
        chevronOf(header.text ?: "")?.let { header.text = it.name }
        header.isAllCaps = !PanelLook.plainNames
        header.setOnClickListener(null)
        header.isClickable = false
    }

    private fun toggle(key: String) {
        if (!collapsed.remove(key)) collapsed.add(key)
        settings.setString(COLLAPSED_KEY, collapsed.joinToString(SEPARATOR))
        // Headers whose row doesn't change aren't bound again when the list is rebuilt, so their arrow turned only
        // once they were scrolled away: they're redrawn here.
        for ((header, shows) in ArrayList(headerKeys.entries)) if (shows == key) showArrow(header, key)
        rebuildPickers()
    }

    /**
     * The chevron after a header's name, drawn over one space: as tall as the line (the icon is 24dp, more than the
     * 12sp line) and centered on the capitals. Keeps the name it was added to, to give it back.
     */
    private class Chevron(val name: String, val collapsed: Boolean, private val icon: Drawable, private val gap: Int) : ReplacementSpan() {
        private val bounds = android.graphics.Rect()

        private fun size(paint: Paint) = Math.round(paint.descent() - paint.ascent())

        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
            if (fm != null) paint.getFontMetricsInt(fm)
            return gap + size(paint)
        }

        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            val size = size(paint)
            paint.getTextBounds("H", 0, 1, bounds)
            val middle = y - bounds.height() / 2f
            val left = Math.round(x) + gap
            val iconTop = Math.round(middle - size / 2f)
            icon.setBounds(left, iconTop, left + size, iconTop + size)
            icon.draw(canvas)
        }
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
