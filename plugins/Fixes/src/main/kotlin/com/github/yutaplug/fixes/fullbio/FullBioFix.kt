package com.github.yutaplug.fixes.fullbio

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.github.yutaplug.fixes.Fix

/**
 * Discord 126.21 cuts About Me off after six lines, in profiles and in the profile editor's preview, with no way to
 * see the rest; newer Discord shows all of it.
 *
 * Those texts (and the editor's field, so the whole bio shows while writing it) now have no line limit.
 */
internal class FullBioFix :
    Fix(
        "FullBio",
        "Full bios",
        "Shows the whole About Me in profiles and the profile editor, instead of cutting it off after six lines.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call -> unlimit(call.args[0] as View, "about_me_text") },
        )
        patcher.patch(
            WidgetEditUserOrGuildMemberProfile::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call -> unlimit(call.args[0] as View, "bio_preview_text", "bio_editor_text_input_field") },
        )
    }

    override fun stop(context: Context) {}

    /** The layouts set six lines once, so it's lifted once, when the screen's views are made. */
    private fun unlimit(root: View, vararg ids: String) {
        for (name in ids) {
            val id = Utils.getResId(name, "id")
            if (id == 0) continue
            root.findViewById<TextView>(id)?.maxLines = Int.MAX_VALUE
        }
    }
}
