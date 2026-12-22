package com.github.yutaplug.fixes.unreadpins

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.views.channelsidebar.GuildChannelSideBarActionsView
import com.discord.widgets.chat.pins.WidgetChannelPinnedMessages
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * A dot on the Pins button (the panel with the member list) while the channel has pins you haven't seen, like desktop.
 * 126.21 was made for it: the button has a pin icon with a dot cut into it, but Discord always says there are no
 * unread pins. This works that out ([PinTimes]) and shows that icon's shape, with newer Discord's blue dot instead of
 * its red one (the "Red dot" option brings the red back).
 *
 * Opening the pins marks them as seen through Discord's API, so the dot goes away on your other devices too.
 */
internal class UnreadPinsFix :
    Fix(
        "UnreadPins",
        "Unread pins",
        "Shows a blue dot on the Pins button, above the member list, when a channel has pinned messages you haven't " +
            "seen yet, like newer Discord. Opening the pins clears it, on your other devices too.",
        requiresRestart = true,
    ) {
    private val redDot = FixOption(
        "unreadPinsRed",
        "Red dot",
        "Makes the dot red, like in older Discord versions, instead of newer Discord's blue.",
        false,
    )

    override val fixOptions get() = listOf(redDot)

    /** Only the color changes, so the buttons are just drawn again. */
    override fun onOptionChanged(option: FixOption) {
        Utils.mainThread.removeCallbacks(refresh)
        Utils.mainThread.post(refresh)
    }

    /** A Pins button's channel, and Discord's own icon to give back. */
    private class Shown(val channelId: Long, val ownIcon: Drawable?)

    /** The Pins buttons that were set up. Main thread only. */
    private val buttons = WeakHashMap<TextView, Shown>()
    private val buttonId by lazy { Utils.getResId("channel_sidebar_actions_pins", "id") }

    private var times: PinTimes? = null

    private val refresh = Runnable {
        for ((button, shown) in ArrayList(buttons.entries)) if (button != null) draw(button, shown)
    }

    override fun start(context: Context) {
        val times = PinTimes(logger) {
            Utils.mainThread.removeCallbacks(refresh)
            Utils.mainThread.post(refresh)
        }
        this.times = times
        times.start(patcher)

        // The button only gets its channel inside its tap's action.
        val tap = Class.forName("com.discord.widgets.channels.WidgetChannelSidebarActions\$configureUI\$7")
        val channelOf = tap.getDeclaredField("\$channelId").apply { isAccessible = true }
        patcher.patch(
            GuildChannelSideBarActionsView::class.java.declaredMethods.single { it.name == "a" && it.parameterTypes.size == 9 },
            Hook { call ->
                val onPins = call.args[3]
                if (!tap.isInstance(onPins)) return@Hook
                val button = (call.thisObject as GuildChannelSideBarActionsView).findViewById<TextView>(buttonId) ?: return@Hook
                try {
                    val shown = Shown(channelOf.getLong(onPins), button.compoundDrawables[1])
                    buttons[button] = shown
                    if (button.isEnabled && times.unread(shown.channelId)) draw(button, shown)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the unread pins dot", e)
                }
            },
        )
        patcher.patch(
            WidgetChannelPinnedMessages::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                val page = call.thisObject as WidgetChannelPinnedMessages
                val channelId = page.mostRecentIntent.getLongExtra("INTENT_EXTRA_CHANNEL_ID", 0L)
                if (times.unread(channelId)) acknowledge(times, channelId)
            },
        )
    }

    override fun stop(context: Context) {
        times?.stop()
        times = null
        // Every button shows its own icon again: nothing is unread without the times.
        Utils.mainThread.removeCallbacks(refresh)
        Utils.mainThread.post {
            refresh.run()
            buttons.clear()
        }
    }

    private fun draw(button: TextView, shown: Shown) {
        val unread = button.isEnabled && times?.unread(shown.channelId) == true
        val icon = (if (unread) unreadIcon(button.context) else null) ?: shown.ownIcon
        button.setCompoundDrawablesWithIntrinsicBounds(null, icon, null, null)
    }

    private fun unreadIcon(context: Context): Drawable? {
        val pin = ownDrawable("ic_pins_unread_24dp") ?: return null
        val dot = ownDrawable("ic_pins_unread_dot_24dp") ?: return null
        pin.setTint(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
        if (isOptionOn(redDot)) dot.setTint(OLD_RED)
        return LayerDrawable(arrayOf(pin, dot))
    }

    private fun ownDrawable(name: String): Drawable? = resources?.let { own ->
        val id = own.getIdentifier(name, "drawable", "com.github.yutaplug.fixes")
        if (id == 0) null else ResourcesCompat.getDrawable(own, id, null)?.mutate()
    }

    private fun acknowledge(times: PinTimes, channelId: Long) {
        val undo = times.markSeen(channelId)
        Utils.threadPool.execute {
            try {
                Http.Request.newDiscordRNRequest("/channels/$channelId/pins/ack", "POST").use { request ->
                    request.executeWithBody("{}").use { response ->
                        if (!response.ok()) throw IllegalStateException("Discord answered ${response.statusCode}")
                    }
                }
            } catch (e: Throwable) {
                logger.error("Couldn't mark the pins as seen", e)
                undo()
            }
        }
    }

    private companion object {
        /** The dot in 126.21's own icon for unread pins (`ic_sidebar_pins_on_dark_24dp`). */
        const val OLD_RED = 0xFFED4245.toInt()
    }
}
