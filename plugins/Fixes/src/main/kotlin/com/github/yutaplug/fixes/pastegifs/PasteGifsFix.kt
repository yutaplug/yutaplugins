package com.github.yutaplug.fixes.pastegifs

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import com.aliucord.patcher.InsteadHook
import com.aliucord.patcher.PreHook
import com.discord.widgets.chat.input.AppFlexInputViewModel
import com.discord.widgets.chat.input.gifpicker.GifAdapterItem
import com.discord.widgets.chat.input.gifpicker.GifCategoryViewModel
import com.discord.widgets.chat.input.gifpicker.GifSearchViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.OpenActivities
import de.robv.android.xposed.XposedBridge

/**
 * Picking a GIF puts its link in the chat box instead of sending it, and the picker stays open as it was, so you can
 * pick more or add text and send it yourself. Its "After picking a GIF" option can close the picker instead, always
 * or only after picking from search results (whose sheet hides the chat box).
 *
 * Both GIF screens (a category, and search results) send from their view model's `selectGif`, which is replaced. The
 * link goes into the chat box through Discord's own chat box view model (`AppFlexInputViewModel.onInputTextAppended`,
 * what the emoji picker uses), which is kept per activity. Right after a pick, Discord closes the picker: a category
 * through `AppFlexInputViewModel.showKeyboardAndHideExpressionTray`, and the search sheet through its own after-pick
 * callback (`WidgetGifPickerSheet$onViewCreated$1`), which also runs that. Both are skipped for a pasted GIF only.
 * If the chat box can't be reached, the GIF is sent and the picker closes as usual.
 */
internal class PasteGifsFix :
    Fix(
        "PasteGifs",
        "Paste GIFs into the chat box",
        "Picking a GIF puts its link in the chat box instead of sending it right away, so you can add a message or " +
            "send it when you're ready. The picker stays open, or closes if you choose so in the options.",
    ) {
    override val alsoReplaces get() = listOf("AppendGifAsUrl")

    private val closeChoice = FixChoice(
        "pasteGifsClose",
        "After picking a GIF",
        "Whether the picker stays open. Search results cover most of the screen, chat box included, so you can " +
            "close the picker only after picking from them.",
        listOf(
            "Keep the picker open" to KEEP_OPEN,
            "Close it after a search" to CLOSE_AFTER_SEARCH,
            "Close it" to CLOSE,
        ),
        KEEP_OPEN,
    )

    override val fixChoices get() = listOf(closeChoice)

    // Read on each pick, so a change needs no restart.
    override fun onChoiceChanged(choice: FixChoice) {}

    private val main = Handler(Looper.getMainLooper())

    /** Set by a paste, for the picker's closing that follows it in the same tap. */
    private var keepPickerOpen = false
    private val forgetKeepOpen = Runnable { keepPickerOpen = false }

    override fun start(context: Context) {
        val paste = InsteadHook { call ->
            val item = call.args[0] as GifAdapterItem.GifItem
            if (pasteIntoChatBox(item.gif.tenorGifUrl)) {
                // Not holding Discord's closing back lets it close the picker and bring up the keyboard as usual.
                keepPickerOpen = when (choiceOf(closeChoice)) {
                    CLOSE -> false
                    CLOSE_AFTER_SEARCH -> call.thisObject !is GifSearchViewModel
                    else -> true
                }
                if (!keepPickerOpen) return@InsteadHook null
                // Discord closes the picker within the same tap; nothing after it should be held back.
                main.removeCallbacks(forgetKeepOpen)
                main.post(forgetKeepOpen)
            } else {
                XposedBridge.invokeOriginalMethod(call.method, call.thisObject, call.args)
            }
            null
        }
        patcher.patch(GifCategoryViewModel::class.java.getDeclaredMethod("selectGif", GifAdapterItem.GifItem::class.java), paste)
        patcher.patch(GifSearchViewModel::class.java.getDeclaredMethod("selectGif", GifAdapterItem.GifItem::class.java), paste)

        val stayOpen = PreHook { call -> if (keepPickerOpen) call.result = null }
        patcher.patch(AppFlexInputViewModel::class.java.getDeclaredMethod("showKeyboardAndHideExpressionTray"), stayOpen)
        // The sheet's callback: its typed invoke and the Function0 bridge.
        val sheetPicked = Class.forName("com.discord.widgets.chat.input.gifpicker.WidgetGifPickerSheet\$onViewCreated\$1")
        for (method in sheetPicked.declaredMethods) {
            if (method.name == "invoke" && method.parameterTypes.isEmpty()) patcher.patch(method, stayOpen)
        }
    }

    override fun stop(context: Context) {
        main.removeCallbacks(forgetKeepOpen)
        keepPickerOpen = false
    }

    private companion object {
        const val KEEP_OPEN = "open"
        const val CLOSE_AFTER_SEARCH = "search"
        const val CLOSE = "close"
    }

    /** Adds [link] to the end of the chat box's text, on its own word. False when there's no chat box to add it to. */
    private fun pasteIntoChatBox(link: String): Boolean = try {
        val activity = OpenActivities.front() as? FragmentActivity
        if (activity == null) {
            false
        } else {
            // The same view model the chat box and picker use: it already exists, so this hands that one back.
            val chatBox = ViewModelProvider(activity).get(AppFlexInputViewModel::class.java)
            val typed = chatBox.viewState?.a ?: ""
            val gap = if (typed.isEmpty() || typed.endsWith(" ") || typed.endsWith("\n")) "" else " "
            chatBox.onInputTextAppended("$gap$link ")
            true
        }
    } catch (e: Throwable) {
        logger.error("Couldn't put the GIF in the chat box, sending it instead", e)
        false
    }
}
