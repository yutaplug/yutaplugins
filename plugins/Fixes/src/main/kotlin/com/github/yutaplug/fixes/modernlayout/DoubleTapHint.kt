package com.github.yutaplug.fixes.modernlayout

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.messagegestures.TapTapFix
import com.lytefast.flexinput.R

/**
 * Newer Discord's "Double tap a message to (emoji) Edit" under the menu's emojis, on messages Tap tap reacts to. Tapping
 * it picks another emoji.
 */
internal class DoubleTapHint(private val tapTap: TapTapFix, private val list: LinearLayout) {
    private var line: LinearLayout? = null
    private var emoji: SimpleDraweeView? = null

    /** Shows it under [emojis], or hides it. */
    fun show(model: WidgetChatListActions.Model, emojis: View?) {
        // Double taps don't reach the pins (type 1).
        val fits = emojis != null && emojis.visibility == View.VISIBLE && model.type == 0 && tapTap.reactsTo(model.message)
        if (!fits) {
            line?.visibility = View.GONE
            return
        }
        val line = line ?: make().also { line = it }
        line.visibility = View.VISIBLE
        val at = list.indexOfChild(emojis) + 1
        if (list.getChildAt(at) !== line) {
            (line.parent as? ViewGroup)?.removeView(line)
            list.addView(line, at)
        }
        emoji?.let { tapTap.showReaction(it) }
    }

    private fun make(): LinearLayout {
        val context = list.context
        val made = LinearLayout(context)
        made.tag = TAG
        made.gravity = Gravity.CENTER
        made.setPadding(0, ThemeUi.dp(context, 8), 0, 0)
        made.minimumHeight = ThemeUi.dp(context, 29)
        made.addView(text("Double tap a message to", "colorTextMuted"))
        val size = ThemeUi.dp(context, 16)
        val gap = ThemeUi.dp(context, 6)
        val image = SimpleDraweeView(context)
        made.addView(image, LinearLayout.LayoutParams(size, size).apply { setMargins(gap, 0, gap, 0) })
        made.addView(text("Edit", "colorTextLink"))
        made.setOnClickListener { tapTap.pickReaction(it.context) { tapTap.showReaction(image) } }
        emoji = image
        return made
    }

    private fun text(shown: String, color: String): TextView {
        val view = TextView(list.context, null, 0, R.i.UiKit_TextView_Subtext)
        view.text = shown
        view.textSize = 14f
        view.setTextColor(ThemeUi.color(list.context, color, 0xFF9A9AA0.toInt()))
        view.layoutParams = LinearLayout.LayoutParams(-2, -2)
        return view
    }

    companion object {
        const val TAG = "fixes:doubleTapHint"
    }
}
