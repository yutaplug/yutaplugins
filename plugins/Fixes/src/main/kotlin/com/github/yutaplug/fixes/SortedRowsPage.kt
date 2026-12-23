package com.github.yutaplug.fixes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SelectDialog
import com.aliucord.fragments.SettingsPage
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.lytefast.flexinput.R
import java.util.Collections

/**
 * A page that sorts rows under a few headers, made from Discord's own rows for sorting a server's channels. Dragging a
 * row moves it, also under another header; tapping it picks where it goes. Saved right away.
 */
internal abstract class SortedRowsPage(
    private val title: String,
    /** What's explained above the first header. */
    private val note: String,
    private val sections: List<Section>,
) : SettingsPage() {
    /** A header with [title]; [action] is what putting a row under it is called. */
    class Section(val title: String, val action: String)

    /** What the list shows: [NOTE] first, then each [Section] followed by the keys of its rows. */
    private val entries = ArrayList<Any>()
    private val rows = Rows()
    private val drag = ItemTouchHelper(Dragging())

    /** Every row's key, in order. */
    protected abstract fun allRows(): List<String>

    /** Which of the sections a row is under. */
    protected abstract fun sectionOf(key: String): Int

    protected abstract fun labelOf(key: String, context: Context): String

    protected abstract fun iconOf(key: String, context: Context): Drawable?

    /** Saves the rows, in order, each with its section. */
    protected abstract fun save(rows: List<Pair<String, Int>>)

    protected abstract fun reset()

    /** What the keys of dividers start with, which the user can put between the rows, or null without any. */
    protected open val dividerKey: String? get() = null

    private fun isDivider(entry: Any?): Boolean {
        val start = dividerKey ?: return false
        return entry is String && entry.startsWith(start)
    }

    protected abstract val resetTitle: String

    protected abstract val resetText: String

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle(title)
        setActionBarSubtitle("Fixes")
        val reset = headerBar.menu.add("Reset")
        reset.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        reset.setOnMenuItemClickListener {
            askReset()
            true
        }
        fill()

        // The list scrolls by itself, so it takes the place of the page's scroll view. That also lets it scroll along
        // with a row dragged to the edge of the screen.
        val context = linearLayout.context
        val scroller = linearLayout.parent as View
        val page = scroller.parent as ViewGroup
        val list = RecyclerView(context)
        list.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))
        list.clipToPadding = false
        list.setPadding(0, 0, 0, ThemeUi.dp(context, 24))
        list.layoutManager = LinearLayoutManager(context)
        list.adapter = rows
        val index = page.indexOfChild(scroller)
        page.removeView(scroller)
        page.addView(list, index, scroller.layoutParams)
        drag.attachToRecyclerView(list)
    }

    private fun fill() {
        entries.clear()
        entries.add(NOTE)
        val all = allRows()
        var index = 0
        while (index < sections.size) {
            entries.add(sections[index])
            for (key in all) if (sectionOf(key) == index) entries.add(key)
            index++
        }
    }

    private fun saveRows() {
        val placed = ArrayList<Pair<String, Int>>()
        var section = 0
        for (entry in entries) {
            if (entry is Section) section = sections.indexOf(entry) else if (entry is String) placed.add(Pair(entry, section))
        }
        save(placed)
    }

    /** The header [position] is under. */
    private fun sectionAt(position: Int): Section {
        var i = position
        while (i > 0) (entries[i--] as? Section)?.let { return it }
        return sections[0]
    }

    private fun dialogs() = ChannelListParts.activityOf(linearLayout.context)?.supportFragmentManager

    private fun pickSection(key: String) {
        val manager = dialogs() ?: return
        val now = sectionAt(entries.indexOf(key))
        val others = sections.filter { it !== now }
        SelectDialog().apply {
            title = labelOf(key, this@SortedRowsPage.linearLayout.context)
            val actions = others.map { it.action }
            items = (if (canDivide(key)) actions + "Add a divider above" else actions).toTypedArray()
            onResultListener = { which -> if (which < others.size) moveUnder(key, others[which]) else addDivider(key) }
        }.show(manager, "FixesSortedRowsPlace")
    }

    /** Only between two rows. */
    private fun canDivide(key: String): Boolean {
        val above = entries.getOrNull(entries.indexOf(key) - 1)
        return dividerKey != null && above is String && !isDivider(above)
    }

    private fun addDivider(key: String) {
        val at = entries.indexOf(key)
        val start = dividerKey ?: return
        if (at < 0) return
        var number = 0
        while (entries.contains(start + number)) number++
        entries.add(at, start + number)
        rows.notifyItemInserted(at)
        saveRows()
    }

    private fun askRemove(divider: String) {
        val manager = dialogs() ?: return
        SelectDialog().apply {
            title = "Divider"
            items = arrayOf("Remove")
            onResultListener = { _ -> removeDivider(divider) }
        }.show(manager, "FixesSortedRowsDivider")
    }

    private fun removeDivider(divider: String) {
        val at = entries.indexOf(divider)
        if (at < 0) return
        entries.removeAt(at)
        rows.notifyItemRemoved(at)
        saveRows()
    }

    /** Puts a row last under [section]'s header. */
    private fun moveUnder(key: String, section: Section) {
        val from = entries.indexOf(key)
        if (from < 0) return
        entries.removeAt(from)
        val next = sections.getOrNull(sections.indexOf(section) + 1)
        val to = if (next == null) entries.size else entries.indexOf(next)
        entries.add(to, key)
        rows.notifyItemMoved(from, to)
        saveRows()
    }

    private fun askReset() {
        val manager = dialogs() ?: return
        val dialog = ConfirmDialog()
        dialog.setTitle(resetTitle)
            .setDescription(resetText)
            .setOnOkListener {
                dialog.dismiss()
                reset()
                fill()
                rows.notifyDataSetChanged()
            }.show(manager, "FixesSortedRowsReset")
    }

    private inner class Dragging : ItemTouchHelper.Callback() {
        override fun getMovementFlags(list: RecyclerView, holder: RecyclerView.ViewHolder): Int =
            if (holder is RowHolder) makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) else 0

        /** Not above the first header, which comes after the explanation. */
        override fun canDropOver(list: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean =
            target.adapterPosition >= FIRST_ROW

        override fun onMove(list: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val from = holder.adapterPosition
            val to = target.adapterPosition
            if (from < FIRST_ROW || to < FIRST_ROW) return false
            val step = if (from < to) 1 else -1
            var at = from
            while (at != to) {
                Collections.swap(entries, at, at + step)
                at += step
            }
            rows.notifyItemMoved(from, to)
            return true
        }

        override fun onSelectedChanged(holder: RecyclerView.ViewHolder?, state: Int) {
            super.onSelectedChanged(holder, state)
            if (state == ItemTouchHelper.ACTION_STATE_DRAG) (holder as? RowHolder)?.overlay?.visibility = View.VISIBLE
        }

        /** The row was let go. */
        override fun clearView(list: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(list, holder)
            (holder as? RowHolder)?.overlay?.visibility = View.INVISIBLE
            saveRows()
        }

        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {}
    }

    private class PlainHolder(view: View) : RecyclerView.ViewHolder(view)

    private class RowHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(Utils.getResId("settings_channel_list_item_hash", "id"))
        val name: TextView = view.findViewById(Utils.getResId("settings_channel_list_item_name", "id"))
        val handle: View = view.findViewById(Utils.getResId("settings_channel_list_item_drag", "id"))
        val overlay: View? = view.findViewById(Utils.getResId("settings_channel_list_item_selected_overlay", "id"))
    }

    private inner class Rows : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount(): Int = entries.size

        override fun getItemViewType(position: Int): Int {
            val entry = entries[position]
            return if (entry is Section) HEADER else if (isDivider(entry)) DIVIDER else if (entry is String) ROW else EXPLANATION
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            if (type == EXPLANATION) {
                val text = TextView(parent.context, null, 0, R.i.UiKit_Settings_Item_SubText)
                text.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                text.text = note
                return PlainHolder(text)
            }
            if (type == HEADER) {
                val header = inflater.inflate(Utils.getResId("settings_channel_list_category_item", "layout"), parent, false)
                header.findViewById<View>(Utils.getResId("settings_channel_list_category_item_drag", "id"))?.visibility = View.GONE
                header.background = null
                return PlainHolder(header)
            }
            val holder = RowHolder(inflater.inflate(Utils.getResId("settings_channel_list_item", "layout"), parent, false))
            holder.overlay?.visibility = View.INVISIBLE
            holder.icon.contentDescription = null
            if (type == DIVIDER) drawDivider(holder)
            holder.itemView.setOnClickListener {
                (entries.getOrNull(holder.adapterPosition) as? String)?.let { key -> if (isDivider(key)) askRemove(key) else pickSection(key) }
            }
            // Holding the row anywhere drags it too.
            holder.handle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) drag.startDrag(holder)
                false
            }
            return holder
        }

        /** "Divider" and a line up to the handle, in place of a row's icon and name. */
        private fun drawDivider(holder: RowHolder) {
            val row = holder.itemView as? RelativeLayout ?: return
            holder.icon.visibility = View.INVISIBLE
            holder.name.text = "Divider"
            holder.name.setTextColor(ThemeUi.color(row.context, "colorTextMuted", Color.GRAY))
            holder.name.layoutParams = (holder.name.layoutParams as RelativeLayout.LayoutParams).apply {
                removeRule(RelativeLayout.START_OF)
                width = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            val line = View(row.context)
            line.setBackgroundColor(ThemeUi.color(row.context, "colorTextMuted", Color.GRAY))
            val place = RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ThemeUi.dp(row.context, 1)))
            place.addRule(RelativeLayout.CENTER_VERTICAL)
            place.addRule(RelativeLayout.END_OF, holder.name.id)
            place.addRule(RelativeLayout.START_OF, holder.handle.id)
            place.marginStart = ThemeUi.dp(row.context, 16)
            place.marginEnd = place.marginStart
            row.addView(line, place)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val entry = entries[position]
            if (entry is Section) {
                holder.itemView.findViewById<TextView>(Utils.getResId("settings_channel_list_category_item_text", "id"))?.text = entry.title
            } else if (entry is String && holder is RowHolder && !isDivider(entry)) {
                val context = holder.itemView.context
                holder.name.text = labelOf(entry, context)
                // The row's layout tints it like its text.
                holder.icon.setImageDrawable(iconOf(entry, context))
            }
        }
    }

    private companion object {
        val NOTE = Any()
        const val FIRST_ROW = 2
        const val ROW = 0
        const val HEADER = 1
        const val EXPLANATION = 2
        const val DIVIDER = 3
    }
}
