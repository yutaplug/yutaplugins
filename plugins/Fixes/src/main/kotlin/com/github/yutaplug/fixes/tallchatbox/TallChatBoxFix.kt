package com.github.yutaplug.fixes.tallchatbox

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.app.AppTransitionActivity
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.readonlykeyboard.FlexInputUpdates
import com.lytefast.flexinput.fragment.FlexInputFragment
import de.robv.android.xposed.XC_MethodHook
import rx.Subscription
import java.lang.ref.WeakReference

/** A button that makes the chat box taller than Discord's five lines, or full screen ([TallBox]). */
internal class TallChatBoxFix :
    Fix(
        "TallChatBox",
        "Expandable chat box",
        "Once your message has five lines, a button under the + makes the chat box taller. From there, another button at " +
            "its top makes it full screen, with only the channel's name above it. Sending or going back makes it small again.",
    ) {
    private val shown = FixChoice(
        "tallChatBoxButton",
        "Show the button",
        "When the button to expand the chat box is there. With fewer than five lines it's next to the +, which leaves a " +
            "bit less room for the text.",
        listOf(
            "From five lines" to "lines",
            "From five lines and while empty" to "empty",
            "Always" to "always",
        ),
        "lines",
    )

    private val height = FixChoice(
        "tallChatBoxHeight",
        "Expanded height",
        "How much of the room between the channel's name and the keyboard the chat box takes when you expand it.",
        listOf(
            "Half" to "50",
            "Two thirds" to "66",
            "Three quarters" to "75",
            "Full screen" to "100",
        ),
        "66",
    )

    override val fixChoices get() = listOf(shown, height)

    /** Weak: each chat box keeps its own. */
    private val boxes = ArrayList<WeakReference<TallBox>>()

    /** The one that's taller now. */
    private var tall: WeakReference<TallBox>? = null
    private var selected: Subscription? = null

    private val icons by lazy {
        TallBox.Icons(
            expand = { own("ic_box_expand_24dp") },
            collapse = { own("ic_box_collapse_24dp") },
            fill = { discords("exo_ic_fullscreen_enter") },
            unfill = { discords("exo_ic_fullscreen_exit") },
        )
    }

    private fun own(name: String): Drawable? {
        val own = resources ?: return null
        val id = own.getIdentifier(name, "drawable", "com.github.yutaplug.fixes")
        return if (id == 0) null else ResourcesCompat.getDrawable(own, id, null)
    }

    private fun discords(name: String): Drawable? {
        val id = ThemeUi.resourceId(name, "drawable")
        return if (id == 0) null else ContextCompat.getDrawable(Utils.appContext, id)
    }

    private fun tallBox(): TallBox? = tall?.get()?.takeIf { it.isTall }

    override fun start(context: Context) {
        shownWhen = pickedShown()
        patcher.patch(
            FlexInputFragment::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call -> addTo(call.args[0] as View) },
        )
        // Sending clears the text through Discord's own update. Deleting it yourself has emptied it before that, and
        // leaves the chat box as it is.
        patcher.patch(
            FlexInputUpdates.configureUI,
            object : XC_MethodHook() {
                private var lengthBefore = 0

                override fun beforeHookedMethod(call: MethodHookParam) {
                    lengthBefore = tallBox()?.textLength ?: 0
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    val hadText = lengthBefore > 0
                    lengthBefore = 0
                    guarded {
                        val box = tallBox()
                        if (hadText && box != null && box.textLength == 0) box.collapse()
                        // Right here, so the text field moves in the same layout as Discord's own changes.
                        updateAll()
                    }
                }
            },
        )
        patcher.patch(
            AppTransitionActivity::class.java.getDeclaredMethod("onBackPressed"),
            PreHook { call ->
                val window = (call.thisObject as AppTransitionActivity).window?.peekDecorView()
                guarded { if (tallBox()?.handleBack(window) == true) call.result = null }
            },
        )
        selected = StoreStream.getChannelsSelected().observeId().subscribe {
            Utils.mainThread.post {
                val box = tallBox() ?: return@post
                if (box.channel != StoreStream.getChannelsSelected().id) guarded { box.collapse() }
            }
        }
        Utils.mainThread.post {
            if (selected == null) return@post
            for (screen in OpenActivities.all()) addTo(screen.window?.peekDecorView() ?: continue)
        }
    }

    private fun addTo(root: View) = guarded {
        val percent = { choiceOf(height).toIntOrNull() ?: 66 }
        val box = TallBox.make(root, icons, percent, { shownWhen }) { tall = WeakReference(it) } ?: return@guarded
        boxes.removeAll { it.get() == null }
        boxes.add(WeakReference(box))
    }

    private fun updateAll() {
        var i = 0
        while (i < boxes.size) boxes[i++].get()?.update()
    }

    /** Kept here, since it's asked for as you type. */
    private var shownWhen = TallBox.Shown.FIVE_LINES

    private fun pickedShown() = when (choiceOf(shown)) {
        "always" -> TallBox.Shown.ALWAYS
        "empty" -> TallBox.Shown.EMPTY_TOO
        else -> TallBox.Shown.FIVE_LINES
    }

    private fun guarded(change: () -> Unit) {
        try {
            change()
        } catch (e: Throwable) {
            logger.error("Couldn't change the chat box's size", e)
        }
    }

    override fun onChoiceChanged(choice: FixChoice) {
        shownWhen = pickedShown()
        guarded {
            // The height is read each time it's expanded.
            tallBox()?.collapse()
            updateAll()
        }
    }

    override fun stop(context: Context) {
        selected?.unsubscribe()
        selected = null
        for (box in boxes) box.get()?.let { guarded { it.undo() } }
        boxes.clear()
        tall = null
    }
}
