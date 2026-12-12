package com.github.yutaplug.fixes.gifpicker

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import com.aliucord.patcher.Hook
import com.discord.databinding.GifItemViewBinding
import com.discord.stores.StoreStream
import com.discord.widgets.chat.input.gifpicker.GifAdapterItem
import com.discord.widgets.chat.input.gifpicker.GifCategoryItem
import com.discord.widgets.chat.input.gifpicker.GifCategoryViewHolder
import com.discord.widgets.chat.input.gifpicker.GifViewHolder
import com.facebook.drawee.controller.AbstractDraweeController
import com.facebook.drawee.controller.AbstractDraweeControllerBuilder
import com.facebook.drawee.view.DraweeView
import com.github.yutaplug.fixes.Fix

/**
 * The GIF picker always played every GIF, ignoring Accessibility → "Automatically play GIFs", and dozens of GIFs
 * playing at once can make it lag. With that option off, each GIF stays on its first frame, and plays once a finger
 * touches it (until it scrolls away), so you can still see what it is without sending it.
 *
 * Worked from the picker's own two bind methods: after each loads its image, Fresco's autoplay listener (which the
 * picker's image request always gets) is taken off the image's controller, as GIF sticker animation does.
 */
internal class GifPickerAnimationFix :
    Fix(
        "GifPickerAnimation",
        "GIF picker animation",
        "Makes the GIF picker follow \"Automatically play GIFs\" in Accessibility: with it off, GIFs in the picker " +
            "stay still instead of all playing at once, and one plays when you touch it.",
    ) {
    @Volatile private var running = false

    /**
     * Plays a still GIF when a finger goes down on it. The touch goes on to the tile, so its press effect, the tap
     * that sends it and the hold that opens its menu all work as before. The GIF plays until the tile shows another
     * one, which is still again.
     */
    private val playOnTouch = object : View.OnTouchListener {
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            if (event.actionMasked != MotionEvent.ACTION_DOWN || !running) return false
            // Fresco's getAnimatable(), renamed in Discord's copy.
            val animatable = (view as? DraweeView<*>)?.controller?.c() ?: return false
            if (!animatable.isRunning) animatable.start()
            return false
        }
    }

    override fun start(context: Context) {
        running = true
        GifPickerImages.stillGifs = { keepStill(it) }

        // Once per tile the picker makes (tiles are reused as it scrolls).
        patcher.patch(
            GifViewHolder.Gif::class.java.getDeclaredConstructor(GifItemViewBinding::class.java),
            Hook { call ->
                val id = GifPickerImages.gifImageId
                if (id != 0) (call.thisObject as GifViewHolder.Gif).itemView.findViewById<View>(id)?.setOnTouchListener(playOnTouch)
            },
        )
        // Each GIF a tile shows.
        patcher.patch(
            GifViewHolder.Gif::class.java.getDeclaredMethod(
                "configure",
                GifAdapterItem.GifItem::class.java,
                Integer.TYPE,
                kotlin.jvm.functions.Function1::class.java,
            ),
            Hook { call -> keepStill((call.thisObject as GifViewHolder.Gif).itemView, GifPickerImages.gifImageId) },
        )
        // Each category preview (Trending GIFs, and the categories under it).
        patcher.patch(
            GifCategoryViewHolder::class.java.getDeclaredMethod(
                "configure",
                GifCategoryItem::class.java,
                kotlin.jvm.functions.Function1::class.java,
            ),
            Hook { call -> keepStill((call.thisObject as GifCategoryViewHolder).itemView, GifPickerImages.previewImageId) },
        )
    }

    override fun stop(context: Context) {
        running = false
        GifPickerImages.stillGifs = null
    }

    private fun keepStill(tile: View, imageId: Int) {
        if (imageId == 0) return
        val image = tile.findViewById<ImageView>(imageId) ?: return
        keepStill(image)
    }

    /** Takes Fresco's autoplay off [image]'s GIF, and stops it if it already started (a memory-cache hit loads at once). */
    private fun keepStill(image: ImageView) {
        if (!running || autoplay()) return
        @Suppress("UNCHECKED_CAST")
        val controller = (image as? DraweeView<*>)?.controller as? AbstractDraweeController<Any?, Any?> ?: return
        controller.A(AbstractDraweeControllerBuilder.a)
        controller.c()?.takeIf { it.isRunning }?.stop()
    }

    private fun autoplay(): Boolean =
        try {
            StoreStream.getUserSettings().isAutoPlayGifsEnabled
        } catch (_: Throwable) {
            true
        }
}
