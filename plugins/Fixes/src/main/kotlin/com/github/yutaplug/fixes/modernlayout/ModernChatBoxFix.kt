package com.github.yutaplug.fixes.modernlayout

import android.content.Context
import android.view.View
import android.widget.RelativeLayout
import com.aliucord.Utils
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.readonlykeyboard.FlexInputUpdates
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference

/**
 * Newer Discord's chat box ([ChatBoxCard]). Done from the chat box's own update, which also runs each time its screen
 * is back in front: by then every fix has added its buttons, and the chat behind the settings changes as you return.
 */
internal class ModernChatBoxFix :
    Fix(
        "ModernChatBox",
        "Modern chat box",
        "The chat box is one rounded card with its buttons inside, instead of separate round buttons around it. The gift " +
            "button is next to the emoji button, the + stays while you type, and messages go behind the chat box.",
    ) {
    private val bigIconsOption = FixOption(
        "modernChatBoxBigIcons",
        "Bigger icons",
        "The icons are as big as in the normal chat box and closer together, instead of newer Discord's size.",
        false,
    )

    override val fixOptions get() = listOf(bigIconsOption)

    private val cards = ArrayList<WeakReference<ChatBoxCard>>()
    private val inputId by lazy { Utils.getResId("main_input_container", "id") }

    override fun start(context: Context) {
        patcher.patch(
            FlexInputUpdates.configureUI,
            // Runs before the other fixes' after-hooks, which look at whether the + shows.
            object : XC_MethodHook(PRIORITY_LOWEST) {
                override fun afterHookedMethod(call: MethodHookParam) = restyle(call.thisObject)
            },
        )
    }

    private fun restyle(update: Any) {
        try {
            val root = FlexInputUpdates.fragmentOf(update)?.view ?: return
            val bar = root.findViewById<View>(inputId)?.parent as? RelativeLayout ?: return
            val card = ChatBoxCard.of(bar) ?: ChatBoxCard.make(bar, isOptionOn(bigIconsOption))?.also { made ->
                cards.removeAll { it.get() == null }
                cards.add(WeakReference(made))
            }
            card?.update()
        } catch (e: Throwable) {
            logger.error("Couldn't restyle the chat box", e)
        }
    }

    override fun stop(context: Context) {
        for (card in cards) card.get()?.undo()
        cards.clear()
    }
}
