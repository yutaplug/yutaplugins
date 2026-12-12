package com.github.yutaplug.fixes.biolength

import android.content.Context
import android.text.InputFilter
import android.view.View
import android.widget.EditText
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StoreStream
import com.discord.widgets.settings.profile.WidgetEditUserOrGuildMemberProfile
import com.github.yutaplug.fixes.Fix
import com.google.android.material.textfield.TextInputLayout
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Discord 126.21 caps the About Me editor (user and server profiles share it) at 190 characters through
 * `@integer/custom_profiles_bio_max_length`. Newer Discord allows 300 behind the `2026-08-user-bio-max-length`
 * user experiment (bucket 1 = 300, otherwise 190), so the limit follows that experiment's assignment.
 */
internal class BioLengthFix :
    Fix(
        "Bio300",
        "300-character bios",
        "Lets your About Me and server profile bios be up to 300 characters instead of 190, like on newer Discord.",
    ) {
    /** The editor's own limit before this fix changed it, to put back when the fix is turned off. */
    // The layout is held weakly: it contains the field, which would otherwise never leave the WeakHashMap.
    private class Native(val wrap: WeakReference<TextInputLayout>, val filters: Array<InputFilter>, val counter: Int)

    private val changed = WeakHashMap<EditText, Native>()

    override fun start(context: Context) {
        patcher.patch(
            WidgetEditUserOrGuildMemberProfile::class.java,
            "onViewBound",
            arrayOf(View::class.java),
            Hook { call -> raiseLimit(call.args[0] as View) },
        )
    }

    override fun stop(context: Context) {
        patcher.unpatchAll()
        Utils.mainThread.post {
            for ((field, native) in ArrayList(changed.entries)) {
                field.filters = native.filters
                native.wrap.get()?.counterMaxLength = native.counter
            }
            changed.clear()
        }
    }

    private fun raiseLimit(root: View) {
        val limit = currentLimit() ?: return
        val wrap = root.findViewById<TextInputLayout>(Utils.getResId("bio_editor_text_input_field_wrap", "id"))
            ?: return
        val field = wrap.editText ?: return
        if (!changed.containsKey(field)) changed[field] = Native(WeakReference(wrap), field.filters, wrap.counterMaxLength)

        val filters = ArrayList<InputFilter>()
        for (filter in field.filters) if (filter !is InputFilter.LengthFilter) filters.add(filter)
        filters.add(InputFilter.LengthFilter(limit))
        field.filters = filters.toTypedArray()
        wrap.counterMaxLength = limit
    }

    /** 300, or null to leave Discord's own 190 when the experiment puts this account in the 190 group. */
    private fun currentLimit(): Int? {
        val experiment = try {
            StoreStream.getExperiments().getUserExperiment(EXPERIMENT, false)
        } catch (error: Throwable) {
            logger.error("Could not read the bio length experiment", error)
            null
        }
        // No assignment means the experiment has been rolled out (or isn't sent anymore): use the new limit.
        return if (experiment == null || experiment.bucket == 1) MAX_LENGTH else null
    }

    private companion object {
        const val EXPERIMENT = "2026-08-user-bio-max-length"
        const val MAX_LENGTH = 300
    }
}
