package com.github.yutaplug.fixes.emojipanel

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.utilities.display.DisplayUtils
import com.discord.widgets.chat.input.emoji.WidgetEmojiAdapter
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.tabletlayout.PickerColumns
import com.lytefast.flexinput.fragment.FlexInputFragment

/**
 * The height of the chat box's emoji, GIF and sticker panel, and how many emojis are in a row. Discord sets the panel to
 * half the screen each time a chat screen is made, and puts as many emojis of 44dp in a row as fit.
 */
internal class EmojiPanelFix :
    Fix(
        "EmojiPanel",
        "Emoji panel size",
        "Changes the height of the chat box's emoji, GIF and sticker panel, by default to newer Discord's, and how many " +
            "emojis are in a row.",
    ) {
    private val height = FixChoice(
        "emojiPanelHeight",
        "Height",
        "How tall the panel with emojis, GIFs and stickers is.",
        listOf(
            "Like newer Discord" to NEWER,
            "A third of the screen" to "33",
            "Two fifths of the screen" to "40",
            "Half the screen (Discord's default)" to "50",
            "Three fifths of the screen" to "60",
            "Two thirds of the screen" to "66",
        ),
        NEWER,
    )
    private val perRow = FixChoice(
        "emojisPerRow",
        "Emojis per row",
        "More makes them smaller, fewer makes them bigger. Also changes the emoji picker for reactions.",
        listOf("As many as fit (Discord's default)" to AUTO) + listOf("5", "6", "7", "8", "9", "10", "11", "12").map { it to it },
        AUTO,
    )

    override val fixChoices get() = listOf(height, perRow)

    /** Also the id of a view inside it, which comes later in the screen. */
    private val panelId by lazy { Utils.getResId("expression_tray_container", "id") }
    private val emojisId by lazy { Utils.getResId("chat_input_emoji_picker_recycler", "id") }

    override fun start(context: Context) {
        val picked = choiceOf(height)
        patcher.patch(
            FlexInputFragment::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call ->
                val panel = (call.args[0] as View).findViewById<View>(panelId) ?: return@Hook
                resize(panel, picked)
                // The room for Android's navigation buttons is only known once it's on the screen.
                panel.addOnAttachStateChangeListener(
                    object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) {
                            v.removeOnAttachStateChangeListener(this)
                            resize(v, picked)
                        }

                        override fun onViewDetachedFromWindow(v: View) {}
                    },
                )
            },
        )
        resizeOpen(picked)

        val count = choiceOf(perRow).toIntOrNull() ?: return
        PickerColumns.emojisPerRow = count
        // Once per picker.
        patcher.patch(
            WidgetEmojiAdapter::class.java.declaredConstructors.first { it.parameterTypes.size == 5 },
            Hook { call -> PickerColumns.setColumns(call.thisObject as WidgetEmojiAdapter, count) },
        )
        // Once per emoji view, not each time one is shown: as wide as its column, and square.
        patcher.patch(
            WidgetEmojiAdapter.EmojiViewHolder::class.java.getDeclaredConstructor(WidgetEmojiAdapter::class.java),
            Hook { call ->
                val emoji = (call.thisObject as RecyclerView.ViewHolder).itemView as? SimpleDraweeView ?: return@Hook
                val params = emoji.layoutParams ?: return@Hook
                params.width = ViewGroup.LayoutParams.MATCH_PARENT
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                emoji.layoutParams = params
                emoji.aspectRatio = 1f
            },
        )
        remakeOpen()
    }

    override fun stop(context: Context) {
        resizeOpen(DISCORDS)
        if (PickerColumns.emojisPerRow == 0) return
        PickerColumns.emojisPerRow = 0
        remakeOpen()
    }

    private fun resizeOpen(picked: String) = inOpenScreens { root -> root.findViewById<View>(panelId)?.let { resize(it, picked) } }

    /** Makes the emojis of pickers that are already there again. */
    private fun remakeOpen() = inOpenScreens { root ->
        root.findViewById<RecyclerView>(emojisId)?.let { PickerColumns.remakeEmojis(it) }
    }

    private fun inOpenScreens(change: (View) -> Unit) {
        Utils.mainThread.post {
            for (screen in OpenActivities.all()) {
                try {
                    change(screen.window?.peekDecorView() ?: continue)
                } catch (e: Throwable) {
                    logger.error("Couldn't change the open emoji panel", e)
                }
            }
        }
    }

    private fun resize(panel: View, picked: String) {
        val params = panel.layoutParams ?: return
        val wanted = heightFor(panel, picked)
        if (params.height == wanted) return
        params.height = wanted
        panel.layoutParams = params
    }

    private fun heightFor(panel: View, picked: String): Int {
        val screen = DisplayUtils.getScreenSize(panel.context).height()
        val half = (screen * 0.5f).toInt()
        val percent = picked.toIntOrNull()
        // In landscape, newer Discord's height would leave no room for the chat.
        if (percent == null) return Math.min(half, ThemeUi.dp(panel.context, NEWER_DP) + navigationBar(panel))
        if (percent == 50) return half
        // Low enough for a phone in landscape, and still with room for a row of emojis.
        return Math.max(Math.min(half, ThemeUi.dp(panel.context, LOWEST_DP)), screen * percent / 100)
    }

    /** The panel goes on behind Android's navigation buttons, with that much space in it. */
    private fun navigationBar(panel: View): Int =
        if (Build.VERSION.SDK_INT >= 23) panel.rootWindowInsets?.stableInsetBottom ?: 0 else 0

    private companion object {
        const val NEWER = "newer"
        const val DISCORDS = "50"
        const val AUTO = "auto"

        /** Measured in a screenshot of newer Discord's Android app, and Discord's own `default_keyboard_height`. */
        const val NEWER_DP = 280
        const val LOWEST_DP = 200
    }
}
