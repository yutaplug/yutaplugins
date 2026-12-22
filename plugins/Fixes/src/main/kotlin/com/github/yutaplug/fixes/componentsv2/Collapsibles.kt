package com.github.yutaplug.fixes.componentsv2

import android.content.Context
import android.graphics.Color
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.github.yutaplug.fixes.ThemeUi
import org.json.JSONObject

/**
 * The items of a collapsible (type 24): a label with an arrow, and components that show while it's open. Which ones
 * are open is only known here (nothing is sent), and kept by message, since chat rows are rebuilt all the time.
 */
internal object Collapsibles {
    /** Items the user opened or closed, by [key]. The rest are as the bot set them. */
    private val toggled = LruCache<String, Boolean>(200)

    fun clear() = toggled.evictAll()

    /** The label is part of it, so a message edited to list something else starts over. */
    fun key(messageId: Long, collapsible: Int, item: Int, label: String) = "$messageId/$collapsible/$item/$label"

    /** One item. [fill] builds its components into the given column, the first time it's open. */
    fun item(context: Context, json: JSONObject, key: String, fill: (LinearLayout) -> Unit): View {
        val label = json.optString("label")
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ThemeUi.dp(context, 8), 0, 0)
        }
        val arrow = ImageView(context).apply {
            setImageResource(Utils.getResId("ic_chevron_down_white_12dp", "drawable"))
            setColorFilter(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
        }
        val header = header(context, label, if (json.isNull("description")) "" else json.optString("description"), arrow)

        fun show(open: Boolean) {
            if (open && panel.childCount == 0) fill(panel)
            panel.visibility = if (open) View.VISIBLE else View.GONE
            arrow.rotation = if (open) 0f else -90f
            header.contentDescription = "$label, " + if (open) "open" else "closed"
        }

        fun isOpen() = toggled.get(key) ?: json.optBoolean("expanded", false)
        show(isOpen())
        header.setOnClickListener {
            val open = !isOpen()
            toggled.put(key, open)
            keepInPlace(header) { show(open) }
        }
        root.addView(header, matchWidth())
        root.addView(panel, matchWidth())
        return root
    }

    /** The label, with its description under it, and the arrow at the end. */
    private fun header(context: Context, label: String, description: String, arrow: View): View {
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // The texts of a row in Discord's select menu sheet, in newer Discord's sizes for these.
        val row = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_select_component_bottom_sheet_item", "layout"), null) as ViewGroup
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun add(name: String, value: String, size: Float, color: String, lines: Int) {
            val view = row.findViewById<TextView>(Utils.getResId(name, "id"))
            row.removeView(view)
            view.text = value
            view.setPadding(0, 0, 0, 0)
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            view.setTextColor(ThemeUi.color(context, color, Color.LTGRAY))
            view.maxLines = lines
            view.ellipsize = android.text.TextUtils.TruncateAt.END
            texts.addView(view, matchWidth())
        }
        add("select_component_sheet_item_title", label, 14f, "colorTextNormal", 1)
        if (description.isNotEmpty()) add("select_component_sheet_item_description", description, 12f, "colorTextMuted", 2)
        header.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val size = ThemeUi.dp(context, 24)
        header.addView(arrow, LinearLayout.LayoutParams(size, size).apply { marginStart = ThemeUi.dp(context, 8) })
        return header
    }

    private fun matchWidth() =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    /**
     * Runs [change], and keeps [view] where it is on the screen. The chat is laid out from the bottom, so a message
     * growing pushed the tapped label up, away from the finger.
     */
    private fun keepInPlace(view: View, change: () -> Unit) {
        var parent = view.parent
        while (parent != null && parent !is RecyclerView) parent = parent.parent
        val list = parent as? RecyclerView
        val before = topOf(view)
        change()
        list ?: return
        list.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    list.viewTreeObserver.removeOnPreDrawListener(this)
                    if (view.isAttachedToWindow) {
                        val moved = topOf(view) - before
                        if (moved != 0) list.scrollBy(0, moved)
                    }
                    return true
                }
            },
        )
    }

    private fun topOf(view: View): Int = IntArray(2).also { view.getLocationInWindow(it) }[1]
}
