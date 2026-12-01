package com.github.yutaplug.fixes.logs

import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.aliucord.fragments.SettingsPage
import com.discord.views.SearchInputView
import com.github.yutaplug.fixes.ThemeUi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reads a log in the app. A search box (Discord's own) narrows it down, the menu picks the lowest level shown and
 * hands what's listed to the share sheet, Downloads or the clipboard, and the toolbar counts it. Rows are Discord's
 * Debug page rows in its level colors: two lines each, tap for all of it, and a copy button. The newest is at the
 * bottom. It's opened with `Utils.openPageWithProxy`, so its own [alive] flag says whether it's still up.
 */
internal class LogReaderPage(private val origin: LogOrigin) : SettingsPage() {
    private val kept = ArrayList<LogRecord>()

    /** [kept] narrowed down by [needle] and [floor], oldest first. */
    private var listed: List<LogRecord> = emptyList()
    private var needle = ""
    private var floor = Severity.VERBOSE

    @Volatile private var alive = false
    private val mainLooper = Handler(Looper.getMainLooper())
    private val inbox = ConcurrentLinkedQueue<LogRecord>()
    private val drainQueued = AtomicBoolean(false)
    private val drain = Runnable { drainInbox() }

    /** A finger is on the list: new entries wait until it lifts. */
    private var touching = false

    private var recycler: RecyclerView? = null
    private var layout: LinearLayoutManager? = null
    private val adapter = RecordRows()

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        removeScrollView()
        setActionBarTitle(origin.heading)
        setActionBarSubtitle("Loading...")
        alive = true
        kept.clear()
        listed = emptyList()
        val context = linearLayout.context

        val menu = headerBar.menu
        menu.add("Levels shown").setOnMenuItemClickListener {
            pickFloor()
            true
        }
        menu.add("Share").setOnMenuItemClickListener {
            LogOutput.share(hostActivity(), origin.fileStem) { asText() }
            true
        }
        menu.add("Save to Downloads").setOnMenuItemClickListener {
            LogOutput.save(linearLayout.context, origin.fileStem) { asText() }
            true
        }
        menu.add("Copy").setOnMenuItemClickListener {
            LogOutput.copy(linearLayout.context, origin.heading) { asText() }
            true
        }

        linearLayout.addView(searchBox(context))

        val manager = LinearLayoutManager(context).apply { reverseLayout = true }
        layout = manager
        recycler = RecyclerView(context).also {
            it.layoutManager = manager
            it.adapter = adapter
            // Any change to the list lays its rows out again, which cancels a tap in progress (Android drops the next
            // finger-up when its row is detached for that). A live log changes several times a second, so new
            // entries wait while a finger is down.
            it.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
                override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> touching = true
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            touching = false
                            if (!inbox.isEmpty() && drainQueued.compareAndSet(false, true)) mainLooper.postDelayed(drain, 150L)
                        }
                    }
                    return false
                }
            })
            linearLayout.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        origin.begin(context.applicationContext) { records -> accept(records) }
    }

    override fun onDestroyView() {
        alive = false
        origin.end()
        mainLooper.removeCallbacks(drain)
        inbox.clear()
        drainQueued.set(false)
        recycler = null
        layout = null
        super.onDestroyView()
    }

    /** Discord's search box, as in its channel picker, with its margins. */
    private fun searchBox(context: Context): View {
        val box = SearchInputView(context, null)
        box.setHint("Search")
        (box.editText as EditText).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                val typed = text?.toString() ?: ""
                box.b(typed)
                needle = typed.trim().lowercase(Locale.ROOT)
                relist()
            }
        })
        val margin = ThemeUi.dp(context, 12)
        box.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(margin, margin, margin, margin) }
        return box
    }

    // region records coming in

    /** Any thread: records wait in [inbox] and are listed together a moment later. */
    private fun accept(records: List<LogRecord>) {
        if (!alive) return
        inbox.addAll(records)
        if (drainQueued.compareAndSet(false, true)) mainLooper.postDelayed(drain, 150L)
    }

    private fun drainInbox() {
        drainQueued.set(false)
        if (!alive || recycler == null) return
        // Tried again when the finger lifts (see the touch listener).
        if (touching) return
        val fresh = ArrayList<LogRecord>()
        while (true) fresh.add(inbox.poll() ?: break)
        if (fresh.isEmpty()) return
        val atNewest = (layout?.findFirstVisibleItemPosition() ?: 0) <= 0
        if (listed.isEmpty()) {
            kept.addAll(fresh)
            trimToCapacity()
            relist()
            return
        }

        kept.addAll(fresh)
        // The oldest go once there are too many; those of them that were listed are at the end of the reversed list.
        val dropped = trimToCapacity()
        var droppedListed = 0
        while (droppedListed < listed.size && dropped.contains(listed[droppedListed])) droppedListed++
        val matching = fresh.filter { fits(it) }
        if (droppedListed == 0 && matching.isEmpty()) return
        val before = listed.size
        listed = listed.subList(droppedListed, before) + matching
        if (droppedListed > 0) adapter.notifyItemRangeRemoved(before - droppedListed, droppedListed)
        // Position 0 is the newest (the list is reversed), so the new ones go in at the front.
        if (matching.isNotEmpty()) adapter.notifyItemRangeInserted(0, matching.size)
        count()
        if (atNewest) recycler?.scrollToPosition(0)
    }

    /** Drops the oldest records past the origin's capacity; returns them (as a set by identity). */
    private fun trimToCapacity(): Set<LogRecord> {
        val overflow = kept.size - origin.capacity
        if (overflow <= 0) return emptySet()
        val gone = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<LogRecord, Boolean>())
        gone.addAll(kept.subList(0, overflow))
        kept.subList(0, overflow).clear()
        return gone
    }

    // endregion

    // region narrowing down

    private fun fits(record: LogRecord): Boolean =
        record.severity.priority >= floor.priority && (needle.isEmpty() || record.haystack.contains(needle))

    private fun relist() {
        listed = kept.filter { fits(it) }
        adapter.notifyDataSetChanged()
        recycler?.scrollToPosition(0)
        count()
    }

    private fun count() {
        val levels = if (floor == Severity.VERBOSE) "" else ", ${floor.label.lowercase(Locale.ROOT)} and up"
        setActionBarSubtitle("${listed.size} of ${kept.size} entries$levels")
    }

    private fun pickFloor() {
        val activity = hostActivity() ?: return
        val levels = Severity.values().filter { it != Severity.FATAL }
        SelectDialog().apply {
            title = "Levels shown"
            items = levels.map { if (it == Severity.VERBOSE) "Everything" else "${it.label} and up" }.toTypedArray()
            onResultListener = { index ->
                floor = levels[index]
                relist()
            }
        }.show(activity.supportFragmentManager, "LogLevels")
    }

    // endregion

    /** What's listed, as one text: a heading, then the records oldest first. */
    private fun asText(): String {
        val records = ArrayList(listed)
        val text = StringBuilder()
        text.append(origin.heading).append(" from ")
            .append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
        if (floor != Severity.VERBOSE) text.append("Levels: ").append(floor.label).append(" and up\n")
        if (needle.isNotEmpty()) text.append("Search: ").append(needle).append('\n')
        text.append("Tokens, passwords, emails, link parameters and IP addresses are hidden.\n\n")
        for (record in records) text.append(record.written()).append('\n')
        return text.toString()
    }

    private fun hostActivity(): FragmentActivity? {
        var context: Context? = linearLayout.context
        while (context is ContextWrapper) {
            if (context is FragmentActivity) return context
            context = context.baseContext
        }
        return Utils.appActivity
    }

    // region rows

    private class RecordHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val message: TextView = itemView.findViewById(Utils.getResId("log_message", "id"))
    }

    /** Discord's Debug page row (`widget_debugging_adapter_item`) with a copy button at its end, newest first. */
    private inner class RecordRows : RecyclerView.Adapter<RecordHolder>() {
        override fun getItemCount() = listed.size

        private fun recordAt(position: Int) = listed[listed.size - 1 - position]

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecordHolder {
            val itemView = LayoutInflater.from(parent.context)
                .inflate(Utils.getResId("widget_debugging_adapter_item", "layout"), parent, false)
            val holder = RecordHolder(itemView)
            val copy = addCopyButton(itemView as LinearLayout, holder.message)
            itemView.setOnClickListener {
                val position = holder.adapterPosition
                if (position < 0 || position >= listed.size) return@setOnClickListener
                val record = recordAt(position)
                record.showAll = !record.showAll
                notifyItemChanged(position)
            }
            copy.setOnClickListener {
                val position = holder.adapterPosition
                if (position < 0 || position >= listed.size) return@setOnClickListener
                LogOutput.copyOne(it.context, recordAt(position))
            }
            return holder
        }

        /**
         * The row is its text over a divider; the text moves into a line with a copy button after it, which looks like
         * Discord's own copy actions (`ic_copy_24dp` in `colorInteractiveNormal`, as in the message menu's Copy Text).
         */
        private fun addCopyButton(row: LinearLayout, message: TextView): ImageView {
            val context = row.context
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val textParams = message.layoutParams as LinearLayout.LayoutParams
            val at = row.indexOfChild(message)
            row.removeView(message)
            // The text keeps its margins, except on the button's side.
            line.addView(
                message,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(textParams.leftMargin, textParams.topMargin, 0, textParams.bottomMargin)
                },
            )
            val size = ThemeUi.dp(context, 40)
            val button = ImageView(context).apply {
                setImageResource(Utils.getResId("ic_copy_24dp", "drawable"))
                setColorFilter(ThemeUi.color(context, "colorInteractiveNormal", 0xFFB9BBBE.toInt()))
                val inset = ThemeUi.dp(context, 10)
                setPadding(inset, inset, inset, inset)
                contentDescription = "Copy"
                val ripple = TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true) &&
                    ripple.resourceId != 0
                ) {
                    setBackgroundResource(ripple.resourceId)
                }
            }
            line.addView(
                button,
                LinearLayout.LayoutParams(size, size).apply {
                    gravity = Gravity.TOP
                    marginEnd = ThemeUi.dp(context, 4)
                },
            )
            row.addView(line, at, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            return button
        }

        override fun onBindViewHolder(holder: RecordHolder, position: Int) {
            val record = recordAt(position)
            holder.message.setTextColor(tint(holder.message.context, record.severity))
            holder.message.maxLines = if (record.showAll) Int.MAX_VALUE else 2
            holder.message.text = if (record.trace == null) record.said else record.said + "\n" + record.trace
        }
    }

    /** The color Discord's Debug page gives each level. */
    private fun tint(context: Context, severity: Severity): Int = when (severity) {
        Severity.VERBOSE -> ThemeUi.color(context, "primary_300", 0xFF8E9297.toInt())
        Severity.DEBUG -> color(context, "status_green_600", 0xFF3BA55C.toInt())
        Severity.WARN -> color(context, "status_yellow_500", 0xFFFAA81A.toInt())
        Severity.ERROR, Severity.FATAL -> color(context, "status_red_500", 0xFFED4245.toInt())
        Severity.INFO -> ThemeUi.color(context, "primary_100", 0xFFDCDDDE.toInt())
    }

    private fun color(context: Context, name: String, fallback: Int): Int {
        val id = Utils.getResId(name, "color")
        return if (id == 0) fallback else ContextCompat.getColor(context, id)
    }

    // endregion
}
