package com.github.yutaplug.fixes.newthemes

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import androidx.constraintlayout.widget.Barrier
import com.aliucord.Logger
import com.discord.databinding.WidgetChannelMembersListItemUserBinding
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListViewHolderMember
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.ThemeUi
import de.robv.android.xposed.XC_MethodHook

/**
 * Aliucord's Decorations core plugin keeps a member's name readable over their nameplate by covering the nameplate's
 * left part with Discord's own background color (a solid box up to the name, then a fade). With the new themes that
 * box is the wrong color, and over a Nitro gradient it shows as a dark block. Here the covers are emptied and the
 * nameplate itself fades out instead, as strongly and over the same stretch, so whatever theme is behind shows through.
 */
internal object NameplateFade {
    fun patch(patcher: FixPatcher, logger: Logger) {
        patcher.patch(
            ChannelMembersListViewHolderMember::class.java
                .getDeclaredConstructor(WidgetChannelMembersListItemUserBinding::class.java),
            // Highest, so it runs after Aliucord's own hook on the constructor has added the nameplate's views.
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(param: MethodHookParam) {
                    try {
                        val binding = param.args[0] as WidgetChannelMembersListItemUserBinding
                        dress(binding.a, binding.f, binding.d)
                    } catch (e: Throwable) {
                        logger.error("Couldn't fade a nameplate", e)
                    }
                }
            },
        )
    }

    /** Aliucord adds the nameplate, then a barrier, its solid cover and its fading cover, in that order. */
    private fun dress(row: ViewGroup, name: View, status: View) {
        var at = 0
        while (at + 3 < row.childCount) {
            val plate = row.getChildAt(at)
            if (plate is SimpleDraweeView && row.getChildAt(at + 1) is Barrier) {
                val solid = row.getChildAt(at + 2)
                val fading = row.getChildAt(at + 3)
                if (solid.javaClass != View::class.java || fading.javaClass != View::class.java) return
                solid.background = null
                fading.background = null
                val fade = Fade(plate, name, status)
                plate.overlay.add(fade)
                // Its own layer, so the fade erases only the nameplate and not what's drawn under the row.
                plate.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fade.follow() }
                return
            }
            at++
        }
    }

    /**
     * Erases the nameplate where Aliucord covered it: 200 of 255 up to 48 dp before the end of the name or status
     * (whichever is longer), then less and less over 96 dp.
     */
    private class Fade(private val plate: View, private val name: View, private val status: View) : Drawable() {
        private val paint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
        private val back = ThemeUi.dp(plate.context, 48).toFloat()
        private val span = ThemeUi.dp(plate.context, 96).toFloat()
        private var start = Float.NaN

        private fun where(): Float = Math.max(name.right, status.right) - plate.left - back

        /** After a layout: redraws the nameplate only when the text's end moved. */
        fun follow() {
            if (where() != start) plate.invalidate()
        }

        override fun draw(canvas: Canvas) {
            val from = where()
            if (from != start) {
                start = from
                val erase = Color.argb(200, 0, 0, 0)
                paint.shader = LinearGradient(from, 0f, from + span, 0f, erase, 0, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, plate.width.toFloat(), plate.height.toFloat(), paint)
        }

        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(colorFilter: ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
