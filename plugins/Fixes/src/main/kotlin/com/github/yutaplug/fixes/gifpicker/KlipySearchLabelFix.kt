package com.github.yutaplug.fixes.gifpicker

import android.content.Context
import android.view.View
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.input.expression.ExpressionTrayTab
import com.discord.widgets.chat.input.expression.ExpressionTrayViewModel
import com.discord.widgets.chat.input.expression.WidgetExpressionTray
import com.discord.widgets.chat.input.gifpicker.WidgetGifPickerSearch
import com.github.yutaplug.fixes.Fix

/**
 * Discord's GIFs now come from Klipy, not Tenor, but 126.21 still says "Search Tenor" in the GIF tab's search bar and
 * on the GIF search screen. Both say "Search Klipy" instead.
 */
internal class KlipySearchLabelFix :
    Fix(
        "KlipySearchLabel",
        "Klipy search label",
        "The GIF picker's search bar says Search Klipy instead of Search Tenor, since Discord's GIFs come from " +
            "Klipy now.",
    ) {
    override fun start(context: Context) {
        // The tray's view state callback (jadx's invoke2; its real name is invoke), after Discord set the bar's text
        // for the open tab. Not the private configureLandingPage it calls, which ART can inline.
        val callback = Class.forName("com.discord.widgets.chat.input.expression.WidgetExpressionTray\$onViewBoundOrOnResume\$1")
        val trayField = callback.getDeclaredField("this\$0").apply { isAccessible = true }
        patcher.patch(
            callback.getDeclaredMethod("invoke", ExpressionTrayViewModel.ViewState::class.java),
            Hook { call ->
                val state = call.args[0] as? ExpressionTrayViewModel.ViewState ?: return@Hook
                if (state.selectedExpressionTab != ExpressionTrayTab.GIF) return@Hook
                val root = (trayField.get(call.thisObject) as? WidgetExpressionTray)?.view ?: return@Hook
                root.findViewById<TextView>(Utils.getResId("expression_tray_search_button", "id"))?.hint = LABEL
                root.findViewById<View>(Utils.getResId("expression_tray_search_bar", "id"))?.contentDescription = LABEL
            },
        )
        // The search screen's box takes its hint from the layout when it's inflated.
        patcher.patch(
            WidgetGifPickerSearch::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val root = call.args[0] as View
                root.findViewById<TextView>(Utils.getResId("search_input_edit_text", "id"))?.hint = LABEL
            },
        )
    }

    override fun stop(context: Context) {}

    private companion object {
        const val LABEL = "Search Klipy"
    }
}
