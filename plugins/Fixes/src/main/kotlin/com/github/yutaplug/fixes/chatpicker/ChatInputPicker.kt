package com.github.yutaplug.fixes.chatpicker

import android.graphics.Rect
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.utilities.images.MGImages
import com.discord.widgets.chat.input.autocomplete.InputAutocomplete
import com.discord.widgets.chat.input.autocomplete.ViewState
import com.github.yutaplug.fixes.FixPatcher
import com.lytefast.flexinput.widget.FlexEditText
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Newer Discord's inline chat box inputs (`@time`, `@game`): typing the keyword, then what you're looking for
 * right after it (`@time 5pm`, `@game mine`), lists choices above the chat box; picking one replaces what was
 * typed. Drawn with 126.21's own slash command option panel (`widget_chat_input_application_commands`) and
 * autocomplete rows, in place of Discord's own suggestions while it shows.
 */
internal class ChatInputPicker(private val keyword: String, private val source: Source) {
    sealed class Row {
        class Header(val text: String) : Row()

        class Choice(val title: String, val subtitle: String?, val iconUrl: String?, val insert: String) : Row()
    }

    interface Source {
        /** What the panel says under the choices. */
        val description: String

        /** Rows for [query] (what follows the keyword, trimmed, maybe empty), or null to show nothing. */
        fun rows(query: String): List<Row>?
    }

    /** One typed `@keyword query`, from [start] to the cursor. */
    private class Token(val start: Int, val end: Int, val query: String)

    // Values are held weakly: a panel and a watcher hold their input (the key), which kept every chat box alive. The
    // input keeps them itself while it lives (as its attach listener and text watcher).
    private val panels = WeakHashMap<FlexEditText, WeakReference<Panel>>()
    private val watched = WeakHashMap<FlexEditText, TextWatcher>()

    fun install(patcher: FixPatcher) {
        patcher.patch(
            InputAutocomplete::class.java,
            "configureUI",
            arrayOf(ViewState::class.java),
            Hook { call ->
                val input = EDIT_TEXT.get(call.thisObject) as? FlexEditText ?: return@Hook
                watch(input)
                update(input)
            },
        )
    }

    fun uninstall() {
        for (input in ArrayList(watched.keys)) watched[input]?.let { input.removeTextChangedListener(it) }
        watched.clear()
        for (panel in ArrayList(panels.values)) panel.get()?.remove()
        panels.clear()
    }

    /** Called when a source's rows changed, e.g. search results arrived. */
    fun refresh() {
        Utils.mainThread.post { for (input in ArrayList(panels.keys)) update(input) }
    }

    private fun watch(input: FlexEditText) {
        if (watched.containsKey(input)) return
        val box = WeakReference(input)
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            // After Discord has updated its own suggestions.
            override fun afterTextChanged(s: Editable?) {
                val shown = box.get() ?: return
                shown.post { update(shown) }
            }
        }
        input.addTextChangedListener(watcher)
        watched[input] = watcher
    }

    private fun tokenIn(input: FlexEditText): Token? {
        val text = input.text ?: return null
        val cursor = input.selectionStart
        if (cursor != input.selectionEnd || cursor < keyword.length || cursor > text.length) return null
        if (cursor < text.length && !Character.isWhitespace(text[cursor])) return null
        var lineStart = cursor
        while (lineStart > 0 && text[lineStart - 1] != '\n') lineStart--
        val line = text.subSequence(lineStart, cursor).toString()
        val at = line.lastIndexOf(keyword)
        if (at < 0) return null
        val start = lineStart + at
        if (start > 0 && !Character.isWhitespace(text[start - 1])) return null
        val rest = line.substring(at + keyword.length)
        if (rest.isNotEmpty() && !Character.isWhitespace(rest[0])) return null
        if (rest.length > MAX_QUERY || rest.indexOf('<') >= 0 || rest.indexOf('@') >= 0) return null
        // Not inside `code`, and not in a slash command.
        var ticks = 0
        for (i in 0 until start) if (text[i] == '`') ticks++
        if (ticks % 2 != 0 || (text.isNotEmpty() && text[0] == '/')) return null
        return Token(start, cursor, rest.trim())
    }

    private fun update(input: FlexEditText) {
        if (!input.isAttachedToWindow) return
        val token = tokenIn(input)
        val rows = if (token != null && input.hasFocus() && input.isShown) source.rows(token.query) else null
        if (token == null || rows == null) {
            panels[input]?.get()?.hide()
            return
        }
        val panel = panels[input]?.get()?.takeIf { !it.removed }
            ?: Panel.create(input, source.description)?.also { panels[input] = WeakReference(it) } ?: return
        panel.show(token, rows) { row -> pick(input, token, row) }
    }

    private fun pick(input: FlexEditText, token: Token, row: Row.Choice) {
        val current = tokenIn(input) ?: return
        if (current.start != token.start) return
        val text = input.text ?: return
        val suffix = if (current.end == text.length) " " else ""
        panels[input]?.get()?.hide()
        text.replace(current.start, current.end, row.insert + suffix)
        input.setSelection(current.start + row.insert.length + suffix.length)
    }

    private class Panel(val input: FlexEditText, val root: ViewGroup) : View.OnAttachStateChangeListener {
        private val recycler = root.findViewById<RecyclerView>(Utils.getResId("chat_input_application_commands_recycler", "id"))
        private var rows: List<Row> = emptyList()
        private var onPick: ((Row.Choice) -> Unit)? = null
        private var shownStart = -1
        private var shownQuery: String? = null
        var removed = false
            private set

        /** Discord's own suggestions, hidden while this shows, with the visibility to give back. */
        private val replaced = HashMap<View, Int>()

        init {
            recycler.layoutManager = LinearLayoutManager(input.context)
            recycler.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = rows.size

                override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 1 else 0

                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                    val layout = if (viewType == 1) "widget_chat_input_command_application_header_item" else "widget_chat_input_autocomplete_item"
                    val view = LayoutInflater.from(parent.context).inflate(Utils.getResId(layout, "layout"), parent, false)
                    return object : RecyclerView.ViewHolder(view) {}
                }

                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                    when (val row = rows[position]) {
                        is Row.Header -> bindHeader(holder.itemView, row)
                        is Row.Choice -> bindChoice(holder.itemView, row)
                    }
                }
            }
            input.addOnAttachStateChangeListener(this)
        }

        private fun bindHeader(view: View, row: Row.Header) {
            view.find<View>("chat_input_application_avatar")?.visibility = View.GONE
            view.find<TextView>("chat_input_application_name")?.apply {
                text = row.text
                // Without its avatar the header would start at the edge; line it up with the rows.
                (layoutParams as? ViewGroup.MarginLayoutParams)?.marginStart = (16 * resources.displayMetrics.density).toInt()
            }
        }

        private fun bindChoice(view: View, row: Row.Choice) {
            view.find<TextView>("chat_input_item_name")?.text = row.title
            view.find<TextView>("chat_input_item_description")?.apply {
                text = row.subtitle
                visibility = if (row.subtitle == null) View.GONE else View.VISIBLE
            }
            view.find<View>("chat_input_item_emoji")?.visibility = View.GONE
            view.find<View>("chat_input_item_status")?.visibility = View.GONE
            view.find<ImageView>("chat_input_item_avatar")?.apply {
                if (row.iconUrl == null) {
                    visibility = View.GONE
                } else {
                    visibility = View.VISIBLE
                    MGImages.setImage(this, row.iconUrl)
                }
            }
            view.setOnClickListener { onPick?.invoke(row) }
        }

        fun show(token: Token, newRows: List<Row>, pick: (Row.Choice) -> Unit) {
            onPick = pick
            if (root.visibility != View.VISIBLE || shownStart != token.start || shownQuery != token.query || rows != newRows) {
                shownStart = token.start
                shownQuery = token.query
                rows = newRows
                recycler.adapter?.notifyDataSetChanged()
                fitHeight()
            }
            for (name in DISCORD_SUGGESTIONS) {
                val view = input.rootView.findViewById<View>(Utils.getResId(name, "id")) ?: continue
                if (view.visibility != View.GONE && !replaced.containsKey(view)) replaced[view] = view.visibility
                view.visibility = View.GONE
            }
            root.visibility = View.VISIBLE
        }

        /** At most half the space above the keyboard, so the chat stays visible. */
        private fun fitHeight() {
            val frame = Rect()
            input.getWindowVisibleDisplayFrame(frame)
            val max = frame.height() / 2
            val width = (root.parent as? View)?.width ?: 0
            recycler.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
            if (width > 0 && max > 0) {
                recycler.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                )
                if (recycler.measuredHeight > max) recycler.layoutParams.height = max
            }
            recycler.requestLayout()
            recycler.scrollToPosition(0)
        }

        fun hide() {
            if (root.visibility == View.GONE) return
            root.visibility = View.GONE
            shownStart = -1
            // Discord sets its suggestions again on its next update; don't fight it.
            replaced.clear()
        }

        fun remove() {
            removed = true
            root.visibility = View.GONE
            for ((view, visibility) in replaced) view.visibility = visibility
            replaced.clear()
            input.removeOnAttachStateChangeListener(this)
            (root.parent as? ViewGroup)?.removeView(root)
        }

        override fun onViewAttachedToWindow(view: View) {}

        override fun onViewDetachedFromWindow(view: View) = remove()

        companion object {
            fun create(input: FlexEditText, description: String): Panel? {
                val wrap = input.rootView.findViewById<LinearLayout>(Utils.getResId("chat_input_wrap", "id")) ?: return null
                val contextBar = wrap.findViewById<View>(Utils.getResId("chat_input_context_bar", "id")) ?: return null
                val root = LayoutInflater.from(input.context)
                    .inflate(Utils.getResId("widget_chat_input_application_commands", "layout"), wrap, false) as ViewGroup
                // A copy of the panel, not the one Discord uses for slash commands.
                root.id = View.NO_ID
                root.visibility = View.GONE
                root.find<TextView>("chat_input_application_commands_option_description")?.text = description
                wrap.addView(root, wrap.indexOfChild(contextBar))
                return Panel(input, root)
            }
        }
    }

    private companion object {
        const val MAX_QUERY = 40

        val DISCORD_SUGGESTIONS = arrayOf(
            "chat_input_mentions_recycler",
            "chat_input_emoji_matching_header",
            "chat_input_categories_recycler",
        )

        val EDIT_TEXT = InputAutocomplete::class.java.getDeclaredField("editText").apply { isAccessible = true }

        fun <T : View> View.find(name: String): T? = findViewById(Utils.getResId(name, "id"))
    }
}
