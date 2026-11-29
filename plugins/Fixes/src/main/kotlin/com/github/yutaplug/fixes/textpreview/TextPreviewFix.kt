package com.github.yutaplug.fixes.textpreview

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.LruCache
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.message.attachment.MessageAttachment
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAttachment
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import java.io.ByteArrayOutputStream
import java.util.Collections

/**
 * Text files sent in chat (logs, code, notes) show only as a file card in Discord 126.21; newer Discord shows their
 * first lines under it.
 *
 * Under a text file's card, its beginning (the first [READ_BYTES] bytes, asked for with a range request so big files
 * aren't downloaded) shows in Discord's code font on its code background: a few lines, and all of what was read when
 * tapped. Files that turn out not to be text show nothing.
 */
internal class TextPreviewFix :
    Fix(
        "TextFilePreview",
        "Text file previews",
        "Shows the first lines of text files sent in chat (like .txt, .log, code and config files) under their card. " +
            "Tap the preview to see more.",
    ) {
    /** Texts read so far, by file address; an empty string for a file that isn't text. */
    private val texts = LruCache<String, String>(40)

    /** Files whose preview is open in full. */
    private val expanded = Collections.synchronizedSet(HashSet<String>())

    private val cardId by lazy { Utils.getResId("chat_list_item_attachment_card", "id") }
    private var codeFont: Typeface? = null

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemAttachment::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                try {
                    val item = call.thisObject as WidgetChatListAdapterItemAttachment
                    show(item.itemView, (call.args[1] as AttachmentEntry).attachment)
                } catch (e: Throwable) {
                    logger.error("Could not show a text file's preview", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        texts.evictAll()
    }

    private fun show(row: View, file: MessageAttachment) {
        val card = row.findViewById<ViewGroup>(cardId) ?: return
        val preview = previewIn(card) ?: return
        val address = file.f()
        val name = file.a() ?: ""
        if (card.visibility != View.VISIBLE || address == null || !isTextName(name) || name.startsWith(MessageAttachment.SPOILER_PREFIX)) {
            preview.tag = null
            (preview.parent as View).visibility = View.GONE
            return
        }
        preview.tag = address
        val known = texts.get(address)
        if (known != null) {
            fill(preview, address, known)
            return
        }
        (preview.parent as View).visibility = View.GONE
        Utils.threadPool.execute {
            val text = try {
                read(address)
            } catch (e: Throwable) {
                logger.warn("Could not read $name: ${e.message}")
                null
            } ?: return@execute
            texts.put(address, text)
            Utils.mainThread.post { if (preview.tag == address) fill(preview, address, text) }
        }
    }

    private fun fill(preview: TextView, address: String, text: String) {
        if (text.isEmpty()) {
            (preview.parent as View).visibility = View.GONE
            return
        }
        val box = preview.parent as PreviewBox
        preview.text = text
        setOpen(box, preview, expanded.contains(address))
        box.visibility = View.VISIBLE
        preview.setOnClickListener {
            val open = !expanded.remove(address)
            if (open) expanded.add(address)
            setOpen(box, preview, open)
        }
    }

    /** Closed: the first few lines. Open: all that was read, in a box that scrolls once it's [OPEN_HEIGHT_DP] tall. */
    private fun setOpen(box: PreviewBox, preview: TextView, open: Boolean) {
        preview.maxLines = if (open) Int.MAX_VALUE else SHORT_LINES
        if (!open) box.scrollTo(0, 0)
    }

    /**
     * The preview under [card]'s contents. The card holds one layout; the first time, it's moved into a column with the
     * preview under it. Rows are reused, so later calls find the column.
     */
    private fun previewIn(card: ViewGroup): TextView? {
        val first = card.getChildAt(0) ?: return null
        if (first.tag == COLUMN_TAG) return ((first as ViewGroup).getChildAt(1) as? ViewGroup)?.getChildAt(0) as? TextView
        val context = card.context
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            tag = COLUMN_TAG
        }
        val params = first.layoutParams
        card.removeView(first)
        column.addView(first, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val pad = ThemeUi.dp(context, 8)
        val box = PreviewBox(context, ThemeUi.dp(context, OPEN_HEIGHT_DP)).apply {
            visibility = View.GONE
            isVerticalScrollBarEnabled = true
            background = GradientDrawable().apply {
                setColor(ThemeUi.color(context, "theme_chat_code", Color.rgb(47, 49, 54)))
                cornerRadius = ThemeUi.dp(context, 4).toFloat()
            }
        }
        val preview = TextView(context).apply {
            setTextColor(ThemeUi.color(context, "colorTextNormal", Color.LTGRAY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = codeFont(context)
            setPadding(pad, pad, pad, pad)
        }
        box.addView(preview, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(
            box,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(pad, 0, pad, pad)
            },
        )
        card.addView(column, params)
        return preview
    }

    /**
     * The preview's box: no taller than [maxHeight], scrolling past it. While it can scroll, it keeps the touch from
     * the chat list, so dragging scrolls the file and not the chat.
     */
    private class PreviewBox(context: Context, private val maxHeight: Int) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN && (canScrollVertically(1) || canScrollVertically(-1))) {
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            return super.onInterceptTouchEvent(event)
        }
    }

    /** Discord's code font (Source Code Pro), or the phone's monospace one. */
    private fun codeFont(context: Context): Typeface {
        codeFont?.let { return it }
        val loaded = try {
            val id = Utils.getResId("sourcecodepro_semibold", "font")
            if (id == 0) null else ResourcesCompat.getFont(context, id)
        } catch (_: Throwable) {
            null
        }
        return (loaded ?: Typeface.MONOSPACE).also { codeFont = it }
    }

    /** The file's beginning as text, or "" when it isn't text. */
    private fun read(address: String): String? {
        val bytes = Http.Request(address).setHeader("Range", "bytes=0-${READ_BYTES - 1}").execute().use { response ->
            if (response.statusCode / 100 != 2) return null
            val out = ByteArrayOutputStream()
            val input = response.stream()
            val buffer = ByteArray(8192)
            while (out.size() < READ_BYTES) {
                val n = input.read(buffer, 0, Math.min(buffer.size, READ_BYTES - out.size()))
                if (n < 0) break
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
        // A zero byte means a binary file, whatever its name says.
        for (b in bytes) if (b.toInt() == 0) return ""
        val text = String(bytes, 0, completeLength(bytes), Charsets.UTF_8).replace("\r\n", "\n").trimEnd()
        return if (bytes.size >= READ_BYTES) "$text\n…" else text
    }

    /** How many of [bytes] to decode so the last UTF-8 character isn't one the range cut in half. */
    private fun completeLength(bytes: ByteArray): Int {
        var lead = bytes.size - 1
        // Back over continuation bytes (10xxxxxx) to the character's first byte.
        while (lead >= 0 && bytes.size - lead <= 4 && (bytes[lead].toInt() and 0xC0) == 0x80) lead--
        if (lead < 0) return bytes.size
        val first = bytes[lead].toInt() and 0xFF
        val needed = when {
            first and 0xE0 == 0xC0 -> 2
            first and 0xF0 == 0xE0 -> 3
            first and 0xF8 == 0xF0 -> 4
            else -> 1
        }
        return if (bytes.size - lead < needed) lead else bytes.size
    }

    private fun isTextName(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        if (dot < 0) return false
        return name.substring(dot + 1).lowercase() in TEXT_EXTENSIONS
    }

    private companion object {
        const val COLUMN_TAG = "fixes.textPreview"
        const val SHORT_LINES = 6
        const val OPEN_HEIGHT_DP = 300
        const val READ_BYTES = 32 * 1024

        val TEXT_EXTENSIONS = hashSetOf(
            "txt", "md", "markdown", "log", "json", "jsonc", "json5", "xml", "html", "htm", "css", "scss", "less",
            "js", "mjs", "cjs", "ts", "jsx", "tsx", "kt", "kts", "java", "gradle", "groovy", "py", "rb", "go", "rs",
            "c", "h", "cpp", "hpp", "cc", "cs", "swift", "dart", "lua", "php", "pl", "r", "sql", "sh", "bash", "zsh",
            "fish", "bat", "cmd", "ps1", "yml", "yaml", "toml", "ini", "cfg", "conf", "properties", "env", "csv",
            "tsv", "diff", "patch", "srt", "vtt", "ass", "smali", "asm", "s", "vue", "svelte", "nix", "cmake", "mk",
        )
    }
}
