package com.github.yutaplug.fixes.viewraw

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.aliucord.views.Button
import com.discord.models.message.Message
import com.discord.models.user.CoreUser
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.copytoast.CopiedMessage
import com.google.android.material.button.MaterialButton
import com.lytefast.flexinput.R

/**
 * One message, raw: Content and Raw Data copy buttons, the message's text as typed, then all its data as JSON
 * ([RawJson]), both in Discord's code block look.
 */
internal class RawMessagePage(private val message: Message) : SettingsPage() {
    /** The page's own open flag: a proxied settings page is never "added" (see CLAUDE.md). */
    private var shown = false

    override fun onDestroyView() {
        shown = false
        super.onDestroyView()
    }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        shown = true
        val context = linearLayout.context
        val author = try {
            message.author?.let { CoreUser(it).username }
        } catch (_: Throwable) {
            null
        }
        setActionBarTitle(if (author != null) "Raw message by $author" else "Raw message")
        setActionBarSubtitle("View Raw")
        linearLayout.removeAllViews()

        val content = message.content.orEmpty()
        val raw = codeBlock(context, "Loading…")

        linearLayout.addView(buttons(context, content, raw))
        linearLayout.addView(codeBlock(context, if (content.isEmpty()) "(no text)" else content))
        linearLayout.addView(divider(context))
        linearLayout.addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply { text = "All raw data" },
        )
        linearLayout.addView(raw)

        // Big messages (many embeds) take a moment: build the JSON off the main thread.
        val colors = RawJson.Colors(
            key = LITERAL,
            string = LITERAL,
            keyword = KEYWORD,
        )
        Utils.threadPool.execute {
            val json = try {
                RawJson(colors).write(message).text
            } catch (error: Throwable) {
                null
            }
            Utils.mainThread.post {
                if (!shown) return@post
                raw.text = json ?: "Couldn't read this message's data."
                raw.tag = json?.toString()
            }
        }
    }

    private fun buttons(context: Context, content: String, raw: TextView): View {
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        val gap = ThemeUi.dp(context, 8)
        row.addView(
            copyButton(context, "Content") { Utils.setClipboard("Message", content) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = gap / 2 },
        )
        row.addView(
            copyButton(context, "Raw Data") {
                val json = raw.tag as? String ?: return@copyButton false
                Utils.setClipboard("Message data", json)
                true
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = gap / 2 },
        )
        row.setPadding(0, 0, 0, gap)
        return row
    }

    private fun copyButton(context: Context, label: String, copy: () -> Any?): Button {
        val button = Button(context)
        button.text = label
        val icon = Utils.getResId("ic_copy_24dp", "drawable")
        if (icon != 0) {
            button.icon = ContextCompat.getDrawable(context, icon)
            button.iconTint = ColorStateList.valueOf(Color.WHITE)
            button.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        }
        button.setOnClickListener {
            if (copy() == false) {
                Utils.showToast("Still loading")
            } else {
                CopiedMessage.show("Copied $label")
            }
        }
        return button
    }

    /** A block like Discord's chat code blocks: its background, border, radius and monospace font. */
    private fun codeBlock(context: Context, text: CharSequence): TextView {
        val block = TextView(context)
        val pad = ThemeUi.dp(context, 8)
        block.setPadding(pad, pad, pad, pad)
        block.text = text
        block.setTextIsSelectable(true)
        block.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        block.setTextColor(ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY))
        block.typeface = monospace(context)
        block.ellipsize = null
        block.setHorizontallyScrolling(false)
        block.background = GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 4).toFloat()
            setColor(ThemeUi.color(context, "theme_chat_code", Color.DKGRAY))
            setStroke(ThemeUi.dp(context, 1), ThemeUi.color(context, "theme_chat_codeblock_border", Color.BLACK))
        }
        block.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        if (TextUtils.isEmpty(text)) block.text = " "
        return block
    }

    private fun divider(context: Context): View {
        val line = View(context)
        line.setBackgroundColor(ThemeUi.color(context, "colorBackgroundModifierAccent", Color.GRAY))
        val margin = ThemeUi.dp(context, 16)
        line.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 1))
            .apply { setMargins(0, margin, 0, margin / 2) }
        return line
    }

    /** Discord's code font (`?attr/font_monospace`, Source Code Pro), or the system's monospace one. */
    private fun monospace(context: Context): Typeface {
        try {
            val attr = Utils.getResId("font_monospace", "attr")
            val value = TypedValue()
            if (attr != 0 && context.theme.resolveAttribute(attr, value, true) && value.resourceId != 0) {
                ResourcesCompat.getFont(context, value.resourceId)?.let { return it }
            }
        } catch (_: Throwable) {
        }
        return Typeface.MONOSPACE
    }

    private companion object {
        /** Discord's code colors (`Code.TextAppearance.Literal` and `.Keyword`). */
        val LITERAL = Color.parseColor("#009688")
        val KEYWORD = Color.parseColor("#e06c75")
    }
}
