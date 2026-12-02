package com.github.yutaplug.fixes.layout

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import b.b.a.a.a as AddContentDialog

/**
 * A taller media picker (the chat box's + button: photos, files and the camera). Its pages (`content_pager`) are as
 * tall as a keyboard, a fixed 280dp; they're set to a share of the screen's height instead, picked in the options.
 */
internal class BiggerMediaPickerFix :
    Fix(
        "BiggerMediaPicker",
        "Bigger media picker",
        "Makes the media picker (the + button by the chat box) taller, so you see more photos and files at once.",
    ) {
    private val heightChoice = FixChoice(
        "biggerMediaPickerHeight",
        "Height",
        "How much of the screen the media picker covers.",
        listOf("Half the screen" to "50", "Two thirds of the screen" to "66", "Almost the whole screen" to "85"),
        "66",
    )

    override val fixChoices get() = listOf(heightChoice)

    /** Read each time the picker opens. */
    override fun onChoiceChanged(choice: FixChoice) {}

    override fun start(context: Context) {
        patcher.patch(
            AddContentDialog::class.java.getDeclaredMethod(
                "onCreateView",
                LayoutInflater::class.java,
                ViewGroup::class.java,
                Bundle::class.java,
            ),
            Hook { call ->
                val root = call.result as? View ?: return@Hook
                val pager = root.findViewById<View>(Utils.getResId("content_pager", "id")) ?: return@Hook
                val percent = choiceOf(heightChoice).toIntOrNull() ?: 66
                val screen = root.resources.displayMetrics.heightPixels
                val params = pager.layoutParams ?: return@Hook
                // Never smaller than Discord's own height (on a short screen in landscape, say).
                params.height = Math.max(params.height, screen * percent / 100)
                pager.layoutParams = params
            },
        )
    }

    override fun stop(context: Context) {}
}
