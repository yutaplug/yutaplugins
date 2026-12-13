package com.github.yutaplug.fixes.newthemes

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Logger
import com.aliucord.patcher.Hook
import com.discord.utilities.mg_recycler.MGRecyclerAdapter
import com.discord.utilities.views.StickyHeaderItemDecoration
import com.discord.widgets.chat.input.emoji.WidgetEmojiAdapter
import com.discord.widgets.chat.input.sticker.OwnedHeaderViewHolder
import com.discord.widgets.chat.input.sticker.WidgetStickerAdapter
import com.github.yutaplug.fixes.FixPatcher

/**
 * The emoji and sticker pickers' section headers ("Frequently used", a server's name) are filled with the panel
 * color, which over a Nitro gradient is a see-through layer: on top of the picker's own, it made each header a
 * darker band across the gradient. With a Nitro theme the headers in the list are left empty, so the picker shows
 * through. The one pinned to the top while scrolling is drawn over the emojis, so it can't be see-through: it draws
 * the gradient and layers that are behind the list at its spot instead, which looks the same.
 */
internal object PickerHeaders {
    fun patch(patcher: FixPatcher, logger: Logger, nitroShown: () -> Boolean) {
        val hook = Hook {
            if (!nitroShown()) return@Hook
            try {
                val holder = it.thisObject as RecyclerView.ViewHolder
                val list = (it.args[0] as MGRecyclerAdapter<*>).recycler
                holder.itemView.background = HeaderBack(list)
            } catch (e: Throwable) {
                logger.error("Couldn't fade a picker header", e)
            }
        }
        patcher.patch(WidgetEmojiAdapter.HeaderViewHolder::class.java.getDeclaredConstructor(WidgetEmojiAdapter::class.java), hook)
        patcher.patch(OwnedHeaderViewHolder::class.java.getDeclaredConstructor(WidgetStickerAdapter::class.java), hook)
    }

    /**
     * A header's background: nothing for a row in [list]; for the pinned copy (never added to a parent), what's
     * behind [list] where it's drawn: the nearest Nitro backdrop under it, and the panel colors between them.
     */
    private class HeaderBack(private val list: RecyclerView) : Drawable() {
        private val cover = Paint()
        private val at = IntArray(2)

        override fun draw(canvas: Canvas) {
            val header = callback as? View ?: return
            if (header.parent != null) return

            // The pinned header is drawn at the list's top, moved up while the next header pushes it out.
            var shift = 0f
            var i = 0
            while (i < list.itemDecorationCount) {
                val decoration = list.getItemDecorationAt(i++)
                if (decoration is StickyHeaderItemDecoration) {
                    shift = header.bottom - StickyHeaderItemDecoration.`access$getStickyHeaderBottom$p`(decoration)
                    break
                }
            }

            // The panel colors from the list down to the backdrop, layered top first (premultiplied).
            var red = 0f
            var green = 0f
            var blue = 0f
            var alpha = 0f
            var backdrop: NitroBackdrop? = null
            var owner: View? = null
            var view: View? = list
            while (view != null && alpha < 1f) {
                val background = view.background
                if (background is NitroBackdrop) {
                    backdrop = background
                    owner = view
                    break
                }
                if (background is ColorDrawable) {
                    val color = background.color
                    val a = (color ushr 24) / 255f * (1f - alpha)
                    red += ((color shr 16) and 0xff) * a
                    green += ((color shr 8) and 0xff) * a
                    blue += (color and 0xff) * a
                    alpha += a
                }
                view = view.parent as? View
            }

            if (backdrop != null && owner != null) {
                list.getLocationInWindow(at)
                val listX = at[0]
                val listY = at[1]
                owner.getLocationInWindow(at)
                backdrop.drawPart(canvas, bounds, (listX - at[0]).toFloat(), listY + shift - at[1])
            }
            if (alpha > 0f) {
                cover.color = (Math.round(alpha * 255f) shl 24) or
                    (Math.round(red / alpha) shl 16) or (Math.round(green / alpha) shl 8) or Math.round(blue / alpha)
                canvas.drawRect(bounds, cover)
            }
        }

        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(colorFilter: ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
