package com.github.yutaplug.fixes.modernlayout

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.overlay.WidgetChatOverlay
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi

/**
 * The line over the chat box ("Slowmode is enabled", who's typing) is a band in the channel list's color. In newer
 * Discord it's on the chat's own, which messages fade out into. With a see-through theme it stays Discord's: that color
 * wouldn't hide the messages under the text.
 */
internal class TypingLineFix :
    Fix(
        ID,
        "Modern typing line",
        "\"Slowmode is enabled\" and who's typing are on the chat's own color, which messages softly fade out into, " +
            "instead of a darker band above the chat box. See-through themes keep the band.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            WidgetChatOverlay::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call -> (call.thisObject as Fragment).view?.let(::dress) },
        )
        Utils.mainThread.post { if (started) forEachChat(::dress) }
    }

    override fun stop(context: Context) {
        Utils.mainThread.post { if (!started) forEachChat(::undress) }
    }

    private fun lineIn(chat: View): View? = chat.findViewById(ThemeUi.resourceId("chat_overlay_typing", "id"))

    private fun dress(chat: View) {
        val line = lineIn(chat) ?: return
        if (line.background is Fade) return
        val color = ThemeUi.color(line.context, "colorBackgroundPrimary", 0)
        if (color ushr 24 != 0xFF) return
        line.background = Fade(color, line.background, ThemeUi.dp(line.context, ABOVE), ThemeUi.dp(line.context, INTO))
        // The fade starts above the line, outside of its view.
        (line.parent as? ViewGroup)?.clipChildren = false
        // Or that part would be cut off while the line fades in and out.
        if (Build.VERSION.SDK_INT >= 24) line.forceHasOverlappingRendering(false)
    }

    private fun undress(chat: View) {
        val line = lineIn(chat) ?: return
        val fade = line.background as? Fade ?: return
        line.background = fade.before
        (line.parent as? ViewGroup)?.clipChildren = true
        if (Build.VERSION.SDK_INT >= 24) line.forceHasOverlappingRendering(true)
    }

    private inline fun forEachChat(run: (View) -> Unit) {
        for (screen in OpenActivities.all()) run(screen.window?.peekDecorView() ?: continue)
    }

    /** [color], fading in from [above] over the line to [into] it. */
    private class Fade(
        private val color: Int,
        /** Discord's own background. */
        val before: Drawable?,
        private val above: Int,
        private val into: Int,
    ) : Drawable() {
        private val paint = Paint(Paint.DITHER_FLAG)

        override fun onBoundsChange(bounds: Rect) {
            val clear = color and 0xFFFFFF
            // Slow at first, so the end of the newest message, right above the line, stays readable.
            paint.shader = LinearGradient(
                0f,
                (bounds.top - above).toFloat(),
                0f,
                (bounds.top + into).toFloat(),
                intArrayOf(clear, clear or (0x1A shl 24), clear or (0x59 shl 24), clear or (0xB8 shl 24), color),
                null,
                Shader.TileMode.CLAMP,
            )
        }

        override fun draw(canvas: Canvas) {
            val area = bounds
            canvas.drawRect(
                area.left.toFloat(),
                (area.top - above).toFloat(),
                area.right.toFloat(),
                area.bottom.toFloat(),
                paint,
            )
        }

        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(filter: ColorFilter?) {}

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        const val ID = "ModernTypingLine"

        /** How far the fade reaches over the line and into it, in dp: it's solid where the text's letters start. */
        private const val ABOVE = 10
        private const val INTO = 8
    }
}
