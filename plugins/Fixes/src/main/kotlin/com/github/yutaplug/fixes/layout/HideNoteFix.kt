package com.github.yutaplug.fixes.layout

import android.content.Context
import android.os.Bundle
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.github.yutaplug.fixes.Fix

/**
 * Hides the Note section (its header and text box) on profiles. Discord never changes those views' visibility, so
 * they're hidden once, when a profile sheet's view is made; a profile already open keeps its note until it's opened
 * again.
 */
internal class HideNoteFix :
    Fix(
        "HideProfileNote",
        "Hide notes",
        "Hides the Note box on profiles.",
    ) {
    override val alsoReplaces get() = listOf("LayoutController")

    private val noteViews by lazy {
        intArrayOf(Utils.getResId("user_sheet_note_header", "id"), Utils.getResId("user_sheet_note_text_field_wrap", "id"))
    }

    override fun start(context: Context) {
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call ->
                val root = call.args[0] as? View ?: return@Hook
                for (id in noteViews) root.findViewById<View>(id)?.visibility = View.GONE
            },
        )
    }

    override fun stop(context: Context) {}
}
