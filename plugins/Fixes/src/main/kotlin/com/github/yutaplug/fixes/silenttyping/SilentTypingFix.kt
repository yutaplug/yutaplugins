package com.github.yutaplug.fixes.silenttyping

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.stores.StoreUserTyping
import com.github.yutaplug.fixes.ChatBoxScroll
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.fragment.FlexInputFragment
import java.lang.ref.WeakReference

/**
 * Others don't see "… is typing" while you type. The chat box tells Discord you're typing through
 * `StoreUserTyping.setUserTyping(channelId)` (a POST to `/channels/{id}/typing`), its only sender; it does nothing
 * while silent typing is on.
 *
 * The "Keyboard button" option puts a keyboard button in the chat box, next to the emoji button, to turn silent
 * typing on and off without opening the settings. It's slashed while silent typing is on. The state is saved, and
 * with the button hidden silent typing is always on, as before.
 */
internal class SilentTypingFix :
    Fix(
        "BetterSilentTyping",
        "Silent typing",
        "Others don't see that you're typing.",
    ) {
    override val alsoReplaces get() = listOf("BestSilentTyping")

    private val buttonOption = FixOption(
        "silentTypingButton",
        "Keyboard button in the chat box",
        "A keyboard button next to the emoji button turns silent typing on and off. It's crossed out while others " +
            "can't see you typing.",
        false,
    )

    private val toastOption = FixOption(
        "silentTypingToast",
        "Message when switched",
        "Shows a short message saying whether silent typing is on or off when you tap the keyboard button.",
        true,
    )

    private val hideOption = FixOption(
        "silentTypingButtonHideTyping",
        "Hide the button while typing",
        "The keyboard button goes away once the chat box has text in it, and comes back when it's empty.",
        false,
    )

    private val opacityChoice = FixChoice(
        "silentTypingButtonOpacity",
        "Button opacity",
        "How see-through the keyboard button is.",
        listOf("Solid" to "100", "75%" to "75", "50%" to "50", "25%" to "25"),
        "100",
    )

    override val fixOptions get() = listOf(buttonOption, hideOption, toastOption)

    override val fixChoices get() = listOf(opacityChoice)

    /** The button shows or goes away at once, in chat boxes already open too; a change to it redraws it. */
    override fun onOptionChanged(option: FixOption) {
        if (option == toastOption) return
        removeButtons()
        if (isOptionOn(buttonOption)) addToOpenChatBoxes()
    }

    override fun onChoiceChanged(choice: FixChoice) {
        val alpha = iconAlpha()
        for (ref in buttons) ref.get()?.imageAlpha = alpha
    }

    /**
     * The opacity, for the button's icon (0-255). It's the icon's and not the view's: the chat box animates its
     * buttons in and out (`animateLayoutChanges`), and fading the button back in when "Hide the button while
     * typing" showed it again set the view's alpha to 1, so it came back fully opaque.
     */
    private fun iconAlpha(): Int = Math.round((choiceOf(opacityChoice).toIntOrNull() ?: 100) * 255 / 100f)

    /** Whether typing is hidden right now. Only the button turns it off; without it, it's always on. */
    private val silent get() = !isOptionOn(buttonOption) || settings.getBool(SILENT_KEY, true)

    /** Every button made, to update their look and remove them; dropped as their chat boxes go. */
    private val buttons = ArrayList<WeakReference<ImageView>>()

    /** The chat boxes' text fields watched for "Hide the button while typing", to stop watching them. */
    private val watched = ArrayList<Pair<WeakReference<EditText>, TextWatcher>>()

    override fun start(context: Context) {
        patcher.patch(
            StoreUserTyping::class.java.getDeclaredMethod("setUserTyping", java.lang.Long.TYPE),
            PreHook { call -> if (silent) call.result = null },
        )
        patcher.patch(
            FlexInputFragment::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call ->
                if (!isOptionOn(buttonOption)) return@Hook
                try {
                    addButton(call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the silent typing button", e)
                }
            },
        )
        // Chat boxes made from here on get the button through onViewCreated. Open ones only get it when the option is
        // turned on (onOptionChanged): at app start the screen isn't built yet, and asking for its decor view then
        // makes Android build it before Discord sets up the window, which left the status bar blank.
    }

    override fun stop(context: Context) = removeButtons()

    // region button

    /** Chat boxes made before the option was on (the chat behind the settings) get the button too. */
    private fun addToOpenChatBoxes() {
        val inputId = Utils.getResId("main_input_container", "id")
        val screens = ArrayList<Activity>(OpenActivities.inBackground())
        OpenActivities.front()?.let { if (!screens.contains(it)) screens.add(it) }
        for (screen in screens) {
            // peekDecorView: never builds a screen's decor view that doesn't exist yet.
            val root = screen.window?.peekDecorView() ?: continue
            val input = root.findViewById<View>(inputId) ?: continue
            try {
                addButton(input.parent as? View ?: continue)
            } catch (e: Throwable) {
                logger.error("Couldn't add the silent typing button", e)
            }
        }
    }

    private fun removeButtons() {
        for (ref in buttons) {
            val button = ref.get() ?: continue
            (button.parent as? ViewGroup)?.removeView(button)
        }
        buttons.clear()
        for ((field, watcher) in watched) field.get()?.removeTextChangedListener(watcher)
        watched.clear()
    }

    /** With "Hide the button while typing", [button] shows only while [field] is empty. */
    private fun followText(field: EditText, button: ImageView) {
        val ref = WeakReference(button)
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                ref.get()?.let { showForText(it, text) }
            }
        }
        field.addTextChangedListener(watcher)
        watched.removeAll { it.first.get() == null }
        watched.add(WeakReference(field) to watcher)
        showForText(button, field.text)
    }

    private fun showForText(button: ImageView, text: CharSequence?) {
        val wanted = if (text.isNullOrEmpty()) View.VISIBLE else View.GONE
        // Only on a change: hiding or showing lays the chat box out again.
        if (button.visibility != wanted) button.visibility = wanted
    }

    /** A copy of the chat box's emoji button (its size, padding and icon color), right after it. */
    private fun addButton(root: View) {
        val input = root.findViewById<ViewGroup>(Utils.getResId("main_input_container", "id")) ?: return
        if (findOurs(input) != null) return
        val emoji = input.findViewById<View>(Utils.getResId("expression_btn_container", "id"))
        val template = LayoutInflater.from(root.context).inflate(Utils.getResId("flex_input_widget", "layout"), null)
        val button = template.findViewById<ImageView>(Utils.getResId("expression_btn", "id")) ?: return
        (button.parent as ViewGroup).removeView(button)
        val context = root.context
        button.id = View.NO_ID
        button.tag = BUTTON_TAG
        // The emoji button starts hidden in the layout (Discord shows it later), and so would this copy.
        button.visibility = View.VISIBLE
        button.minimumWidth = 0
        button.minimumHeight = 0
        // Before the emoji button. Its own padding is the gap between them; a little on the outer side.
        button.setPaddingRelative(ThemeUi.dp(context, 4), ThemeUi.dp(context, 8), 0, ThemeUi.dp(context, 8))
        button.imageAlpha = iconAlpha()
        button.setOnClickListener { view ->
            val now = !silent
            settings.setBool(SILENT_KEY, now)
            for (ref in buttons) ref.get()?.let { showState(it) }
            if (isOptionOn(toastOption)) Utils.showToast(if (now) "Silent typing on: others won't see you typing" else "Silent typing off")
            view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        }
        showState(button)
        ChatBoxScroll.keepRight(input)
        input.addView(
            button,
            if (emoji == null) input.childCount else input.indexOfChild(emoji),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_VERTICAL
            },
        )
        buttons.removeAll { it.get() == null }
        buttons.add(WeakReference(button))
        if (isOptionOn(hideOption)) root.findViewById<EditText>(Utils.getResId("text_input", "id"))?.let { followText(it, button) }
    }

    private fun findOurs(input: ViewGroup): View? {
        var i = 0
        while (i < input.childCount) {
            val child = input.getChildAt(i++)
            if (child.tag == BUTTON_TAG) return child
        }
        return null
    }

    private fun showState(button: ImageView) {
        // Its own copy: the button sets its opacity on the icon, which would otherwise reach every keyboard icon.
        val icon = ContextCompat.getDrawable(button.context, Utils.getResId("ic_keyboard_24dp", "drawable"))?.mutate() ?: return
        val on = silent
        val color = ThemeUi.color(button.context, "flexInputIconColor", 0xFFB9BBBE.toInt())
        button.setImageDrawable(if (on) Slashed(icon, ThemeUi.dp(button.context, 2).toFloat(), color) else icon)
        button.contentDescription = if (on) "Silent typing is on" else "Silent typing is off"
    }

    /**
     * [inner] with a diagonal slash across it, in its own color, like Discord's muted icons: the line is cut out
     * of the icon with a gap on each side, then drawn.
     */
    private class Slashed(private val inner: Drawable, private val width: Float, private val color: Int) : Drawable() {
        private val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            strokeCap = Paint.Cap.ROUND
        }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

        override fun draw(canvas: Canvas) {
            val b = bounds
            inner.bounds = b
            val layer = canvas.saveLayer(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), null)
            inner.draw(canvas)
            val inset = b.width() * 0.12f
            val x1 = b.left + inset
            val y1 = b.top + inset
            val x2 = b.right - inset
            val y2 = b.bottom - inset
            cut.strokeWidth = width * 3
            canvas.drawLine(x1, y1, x2, y2, cut)
            canvas.restoreToCount(layer)
            line.color = color
            line.alpha = inner.alpha
            line.strokeWidth = width
            line.colorFilter = inner.colorFilter
            canvas.drawLine(x1, y1, x2, y2, line)
        }

        override fun getIntrinsicWidth() = inner.intrinsicWidth

        override fun getIntrinsicHeight() = inner.intrinsicHeight

        override fun setAlpha(alpha: Int) {
            inner.alpha = alpha
        }

        override fun setColorFilter(filter: ColorFilter?) {
            inner.colorFilter = filter
        }

        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    // endregion

    private companion object {
        /** Whether silent typing is on, switched by the button. */
        const val SILENT_KEY = "silentTypingOn"
        const val BUTTON_TAG = "FixesSilentTypingButton"
    }
}
