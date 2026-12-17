package com.github.yutaplug.fixes.voice

import android.content.res.Resources
import android.os.Bundle
import android.view.View
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.views.CheckedSetting
import com.google.android.material.bottomsheet.BottomSheetBehavior

/**
 * Newer Discord's "Stream Settings", shown before a screen share starts: a stream mode, whether the phone's sound is
 * shared, and Start Streaming. Closing it any other way starts nothing and saves nothing.
 */
internal class StreamSettingsSheet(private val ask: Ask? = null) : BottomSheet() {
    /** A quality to pick: a resolution and a frame rate, as [ScreenShareQuality]'s choices save them. */
    class Mode(
        val title: String,
        val subtitle: String?,
        val icon: String?,
        val resolution: String,
        val fps: String,
    )

    /** What to show. [audio] is null where Android can't share sound. [start] gets the picked mode and the sound switch. */
    class Ask(
        val modes: List<Mode>,
        val selected: Int,
        val audio: Boolean?,
        val icons: Resources?,
        val start: (Mode, Boolean?) -> Unit,
    )

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val ask = ask
        if (ask == null) {
            // Android brought the sheet back without its call screen (after turning the phone, for example).
            dismiss()
            return
        }
        val context = requireContext()
        setBottomSheetCollapsedStateDisabled()
        setBottomSheetState(BottomSheetBehavior.STATE_EXPANDED)

        addView(SheetRows.header(context, "Stream Mode"))
        var selected = ask.selected
        val rows = ask.modes.map { SheetRows.radio(context, it.title, it.subtitle, it.icon, ask.icons) }
        for ((index, row) in rows.withIndex()) {
            row.isChecked = index == selected
            row.e {
                selected = index
                for ((other, each) in rows.withIndex()) each.isChecked = other == index
            }
            addView(row)
        }

        var audio = ask.audio
        if (audio != null) {
            addView(SheetRows.header(context, "Stream Audio"))
            val type = CheckedSetting.ViewType.SWITCH
            val row = Utils.createCheckedSetting(context, type, "Share App Audio", null)
            row.isChecked = audio
            row.setOnCheckedListener { on -> audio = on }
            addView(row)
        }

        addView(
            SheetRows.button(context, "Start Streaming") {
                ask.start(ask.modes[selected], audio)
                dismiss()
            },
        )
    }
}
