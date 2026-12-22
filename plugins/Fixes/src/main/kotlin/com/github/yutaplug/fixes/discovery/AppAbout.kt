package com.github.yutaplug.fixes.discovery

import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.componentsv2.V2Views

/** An app's description in Markdown, on its Discover page and its page in a server's integrations. */
internal object AppAbout {
    /** Adds Discord's message text view (Markdown, links, emoji) to [page], hidden until [show]. */
    fun addTo(page: LinearLayout, logger: Logger): SimpleDraweeSpanTextView? = try {
        val context = page.context
        val holder = FrameLayout(context)
        LayoutInflater.from(context).inflate(Utils.getResId("widget_chat_list_adapter_item_text", "layout"), holder, true)
        val text = holder.findViewById<SimpleDraweeSpanTextView>(Utils.getResId("chat_list_adapter_item_text", "id"))
        (text.parent as ViewGroup).removeView(text)
        text.setPadding(0, 0, 0, 0)
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        text.visibility = View.GONE
        page.addView(
            text,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = ThemeUi.dp(context, 20) },
        )
        text
    } catch (e: Throwable) {
        logger.error("Couldn't add the description", e)
        null
    }

    fun show(view: SimpleDraweeSpanTextView, about: String, logger: Logger) {
        try {
            view.setDraweeSpanStringBuilder(V2Views.markdown(view.context, about, 0L))
        } catch (e: Throwable) {
            logger.error("Couldn't show the description as Markdown", e)
            view.text = about
        }
        view.visibility = View.VISIBLE
    }
}
