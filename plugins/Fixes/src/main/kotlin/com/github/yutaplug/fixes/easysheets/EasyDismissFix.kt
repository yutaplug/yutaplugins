package com.github.yutaplug.fixes.easysheets

import android.content.Context
import android.view.View
import com.aliucord.patcher.PreHook
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.material.bottomsheet.BottomSheetBehavior

/**
 * Menus that slide up from the bottom only close when they're dragged down more than half of their height, and a quick
 * swipe hardly counts. Here a shorter drag or a quick swipe is enough. Discord asks once, when the finger is lifted.
 *
 * A menu dragged by a part that doesn't scroll has a second rule: one that may close still opens fully instead when it was let
 * go slowly above the middle of the screen. Such a release is passed on as a quick one.
 */
internal class EasyDismissFix :
    Fix(
        "EasyDismiss",
        "Easier to swipe menus away",
        "Menus that slide up from the bottom, like the one from holding a message, close with a short or quick swipe " +
            "down, like in newer Discord. Pick how far you have to swipe in its options.",
    ) {
    private val distance = FixChoice(
        "easyDismissDistance",
        "Swipe distance",
        "How much of the menu you have to swipe down when you do it slowly. A quick swipe always closes it.",
        listOf("Short" to "12", "Medium" to "25", "Long" to "40"),
        "25",
    )

    override val fixChoices get() = listOf(distance)

    override fun start(context: Context) {
        val share = (choiceOf(distance).toIntOrNull() ?: 25) / 100f
        val quick = ThemeUi.dp(context, QUICK_DP_PER_SECOND)
        val started = ThemeUi.dp(context, STARTED_DP)
        patcher.patch(
            BottomSheetBehavior::class.java.getDeclaredMethod("shouldHide", View::class.java, Float::class.javaPrimitiveType),
            PreHook { call ->
                val closes =
                    closes(call.thisObject as BottomSheetBehavior<*>, call.args[0] as View, call.args[1] as Float, share, quick, started)
                if (closes != null) call.result = closes
            },
        )
        // BottomSheetBehavior's drag callback.
        val drag = Class.forName("com.google.android.material.bottomsheet.BottomSheetBehavior\$d")
        val owner = drag.getDeclaredField("a").apply { isAccessible = true }
        val float = Float::class.javaPrimitiveType
        patcher.patch(
            drag.getDeclaredMethod("onViewReleased", View::class.java, float, float),
            PreHook { call ->
                val speed = call.args[2] as Float
                if (speed < 0f) return@PreHook
                val sheet = owner.get(call.thisObject) as? BottomSheetBehavior<*> ?: return@PreHook
                if (!sheet.hideable) return@PreHook
                if (closes(sheet, call.args[0] as View, speed, share, quick, started) != true) return@PreHook
                call.args[1] = 0f
                call.args[2] = Math.max(speed, Math.max(quick, DISCORD_QUICK) + 1f)
            },
        )
    }

    /** Whether letting [view] go at [speed] closes it, or null to leave it to Discord. */
    private fun closes(sheet: BottomSheetBehavior<*>, view: View, speed: Float, share: Float, quick: Int, started: Int): Boolean? {
        // Menus without a half-open stop close on any swipe already.
        if (sheet.skipCollapsed) return null
        val moved = view.top - sheet.collapsedOffset
        // From fully to half open, as before.
        if (moved < 0) return null
        return when {
            // Swiped back up.
            speed < -quick -> false
            speed > quick -> moved >= started
            else -> moved >= Math.max(started.toFloat(), (sheet.parentHeight - sheet.collapsedOffset) * share)
        }
    }

    override fun stop(context: Context) {}

    private companion object {
        const val QUICK_DP_PER_SECOND = 400

        /** The speed Discord calls quick, in pixels per second. */
        const val DISCORD_QUICK = 500

        /** How far a quick swipe has to move the menu, so scrolling it back to its top doesn't close it. */
        const val STARTED_DP = 24
    }
}
