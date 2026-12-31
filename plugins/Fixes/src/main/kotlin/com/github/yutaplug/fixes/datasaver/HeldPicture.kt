package com.github.yutaplug.fixes.datasaver

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.view.View
import androidx.core.content.ContextCompat
import com.facebook.drawee.generic.GenericDraweeHierarchy
import com.facebook.drawee.view.DraweeView
import com.github.yutaplug.fixes.ThemeUi
import java.io.IOException
import java.util.WeakHashMap

/** Given to Discord's image loader in place of a picture. One for all, without a stack trace: it isn't an error. */
internal object PictureHeld : IOException("Held back by Data saver") {
    override fun fillInStackTrace(): Throwable = this
}

/** Shown where a message's picture was held back, so there's something to tap: a tile with a picture icon. */
internal class HeldPicture(context: Context) : Drawable() {
    private val fill = ThemeUi.color(context, "colorBackgroundSecondary", Color.DKGRAY)
    private val side = ThemeUi.dp(context, 24)
    private val icon: Drawable? = ThemeUi.resourceId("ic_flex_input_image_24dp_dark", "drawable").let { id ->
        if (id == 0) return@let null
        ContextCompat.getDrawable(context, id)?.mutate()?.apply {
            setColorFilter(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY), PorterDuff.Mode.SRC_IN)
        }
    }

    override fun draw(canvas: Canvas) {
        val saved = canvas.save()
        canvas.clipRect(bounds)
        canvas.drawColor(fill)
        canvas.restoreToCount(saved)
        val icon = icon ?: return
        val left = bounds.centerX() - side / 2
        val top = bounds.centerY() - side / 2
        icon.setBounds(left, top, left + side, top + side)
        icon.draw(canvas)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        /** Fresco's place for what's shown when a picture couldn't be loaded. */
        private const val WHEN_FAILED = 5

        private val prepared = WeakHashMap<View, Boolean>()

        /** Has [picture] show the tile whenever its picture doesn't load. Main thread. */
        fun prepare(picture: View?) {
            if (picture == null || prepared.containsKey(picture)) return
            val hierarchy = (picture as? DraweeView<*>)?.hierarchy as? GenericDraweeHierarchy ?: return
            hierarchy.o(WHEN_FAILED, HeldPicture(picture.context))
            prepared[picture] = true
        }
    }
}
