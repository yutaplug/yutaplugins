package com.github.yutaplug.fixes.emojipanel

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.utilities.display.DisplayUtils
import com.discord.widgets.chat.input.emoji.EmojiCategoryAdapter
import com.discord.widgets.chat.input.emoji.WidgetEmojiAdapter
import com.discord.widgets.chat.input.emoji.WidgetEmojiPicker
import com.discord.widgets.chat.input.expression.WidgetExpressionTray
import com.discord.widgets.chat.input.sticker.OwnedHeaderViewHolder
import com.discord.widgets.chat.input.sticker.StickerCategoryAdapter
import com.discord.widgets.chat.input.sticker.WidgetStickerPicker
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.tabletlayout.PickerColumns
import com.lytefast.flexinput.fragment.FlexInputFragment
import java.lang.ref.WeakReference

/**
 * The chat box's emoji, GIF and sticker panel: newer Discord's look ([PanelLook]), its height, and how many emojis are
 * in a row. Discord sets the panel to half the screen each time a chat screen is made, and puts as many emojis of 44dp
 * in a row as fit.
 */
internal class EmojiPanelFix :
    Fix(
        "EmojiPanel",
        "Modern emoji panel",
        "Newer Discord's panel for emojis, GIFs and stickers, which you can drag up over the chat. Its options also " +
            "change its height and how many emojis are in a row.",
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

    private val newerLook = FixOption(
        "emojiPanelNewerLook",
        "Newer look",
        "Drag the panel anywhere, or the bar at its top, to make it taller, smaller or close it. Also rounder tabs and " +
            "search box, and a lower row of categories and servers, which leaves more room for emojis.",
        true,
    )

    override val fixOptions get() = listOf(newerLook)
    override val fixChoices get() = listOf(height, perRow)

    /** Weak: each panel keeps its own. */
    private val looks = ArrayList<WeakReference<PanelLook>>()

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

        if (isOptionOn(newerLook)) startLook(picked)
        val count = choiceOf(perRow).toIntOrNull() ?: return remakeOpen()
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

    // region newer look

    private fun startLook(picked: String) {
        PanelLook.plainNames = true
        // Each of these runs once per picker or per view, not each time something is shown.
        patcher.patch(
            WidgetExpressionTray::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val fragment = call.thisObject as WidgetExpressionTray
                // Its view is in the chat box by then, and the skin tone button next to the search box.
                Utils.mainThread.post { restyle(fragment, picked) }
            },
        )
        for (picker in arrayOf<Class<out Fragment>>(WidgetEmojiPicker::class.java, WidgetStickerPicker::class.java)) {
            patcher.patch(
                picker.getDeclaredMethod("onViewBound", View::class.java),
                Hook { call ->
                    val view = call.args[0] as View
                    Utils.mainThread.post { if (PanelLook.plainNames && isInPanel(view)) PanelLook.lowerBar(view, true) }
                },
            )
        }
        for (adapter in arrayOf(EmojiCategoryAdapter::class.java, StickerCategoryAdapter::class.java)) {
            patcher.patch(
                adapter.declaredMethods.first { it.name == "onCreateViewHolder" && it.returnType != RecyclerView.ViewHolder::class.java },
                Hook { call -> (call.result as? RecyclerView.ViewHolder)?.let { PanelLook.restyleCategory(it.itemView) } },
            )
        }
        for (header in arrayOf(WidgetEmojiAdapter.HeaderViewHolder::class.java, OwnedHeaderViewHolder::class.java)) {
            patcher.patch(
                header.declaredConstructors.first { it.parameterTypes.size == 1 },
                Hook { call -> PanelLook.restyleHeader((call.thisObject as RecyclerView.ViewHolder).itemView) },
            )
        }
        Utils.mainThread.post {
            for (screen in OpenActivities.all()) {
                for (tray in traysIn((screen as? FragmentActivity)?.supportFragmentManager ?: continue)) restyle(tray, picked)
            }
        }
        restylePickers(true)
    }

    private fun restyle(fragment: WidgetExpressionTray, picked: String) {
        // Turned off meanwhile.
        if (!PanelLook.plainNames) return
        try {
            val panel = fragment.view?.parent as? View ?: return
            val look = PanelLook.make(fragment) { heightFor(panel, picked) } ?: return
            looks.removeAll { it.get() == null }
            looks.add(WeakReference(look))
        } catch (e: Throwable) {
            logger.error("Couldn't restyle the emoji panel", e)
        }
    }

    private fun traysIn(manager: FragmentManager): List<WidgetExpressionTray> {
        val found = ArrayList<WidgetExpressionTray>()
        for (fragment in manager.fragments) {
            if (fragment is WidgetExpressionTray) found.add(fragment) else if (fragment.isAdded) found.addAll(traysIn(fragment.childFragmentManager))
        }
        return found
    }

    /** Not the picker for reactions, a sheet of its own. */
    private fun isInPanel(picker: View): Boolean {
        val place = (picker.parent as? View)?.id ?: return false
        return place == ThemeUi.resourceId("expression_tray_emoji_picker_content", "id") ||
            place == ThemeUi.resourceId("expression_tray_sticker_picker_content", "id")
    }

    /** Pickers that were already there. The name pinned at the top of their list changes once the chat is opened again. */
    private fun restylePickers(on: Boolean) = inOpenScreens { root ->
        for (name in arrayOf("emoji_picker", "sticker_picker")) {
            root.findViewById<View>(ThemeUi.resourceId("${name}_container", "id"))?.takeIf { isInPanel(it) }?.let { PanelLook.lowerBar(it, on) }
            root.findViewById<RecyclerView>(ThemeUi.resourceId("${name}_category_recycler", "id"))?.let { PanelLook.remake(it) }
        }
    }

    private fun stopLook() {
        if (!PanelLook.plainNames) return
        PanelLook.plainNames = false
        for (look in looks) {
            try {
                look.get()?.undo()
            } catch (e: Throwable) {
                logger.error("Couldn't give the emoji panel its old look back", e)
            }
        }
        looks.clear()
        restylePickers(false)
    }

    // endregion

    override fun stop(context: Context) {
        stopLook()
        resizeOpen(DISCORDS)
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
