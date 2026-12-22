package com.github.yutaplug.fixes.readablenames

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Logger
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * How bright it is behind a list. Read from what's really drawn there: the backgrounds of the list and the views around
 * it, down to the first solid one. That way it's right with any theme (Discord's, New themes with its gradients, the
 * Themes plugin with its colors and pictures) without knowing about them.
 *
 * Mostly that's one solid color. Gradients and pictures are drawn into a tiny image whose average counts: names scroll
 * over all of it, so there's no one spot to look at. An animated picture isn't a background but a view of its own, so
 * only what's around it counts.
 *
 * Kept per list. A new theme makes the screens again, and their lists with them. Main thread only.
 */
internal class ListBackdrop(private val logger: Logger) {
    private val known = WeakHashMap<View, Double>()

    /** Lists that are looked at again soon. */
    private val waiting = WeakHashMap<View, Boolean>()

    fun behind(list: RecyclerView): Double {
        known[list]?.let { return it }
        val read = try {
            read(list)
        } catch (e: Throwable) {
            // E.g. a picture that only the graphics chip can draw. It won't work the next time either.
            logger.warn("Couldn't read what's behind a list, using the theme's color", e)
            themeColor(list).also { known[list] = it }
        }
        if (read != null) {
            known[list] = read
            return read
        }
        readSoon(list)
        return themeColor(list)
    }

    fun clear() {
        known.clear()
        waiting.clear()
    }

    /** What the list would be on without any custom background. */
    private fun themeColor(view: View): Double = NameContrast.brightness(ThemeUi.color(view.context, BACKGROUND, DARK))

    /** The first names are set before the screen is drawn for the first time, when a picture has no size yet. */
    private fun readSoon(list: RecyclerView) {
        if (waiting.put(list, true) != null) return
        list.postDelayed({
            // Not there anymore when the fix was turned off meanwhile.
            if (waiting.remove(list) != null && known[list] == null) {
                val assumed = themeColor(list)
                // Still too soon: the next name shown tries again.
                val found = try {
                    read(list)
                } catch (_: Throwable) {
                    assumed
                }
                if (found != null) {
                    known[list] = found
                    if (found != assumed) list.adapter?.notifyDataSetChanged()
                }
            }
        }, SOON_MS)
    }

    /** Null when it can't be known yet. */
    private fun read(list: RecyclerView): Double? {
        // From the list outwards: each view with a background, and where the list is in it.
        val views = ArrayList<View>()
        val places = ArrayList<IntArray>()
        var solid = false
        var view: View? = list
        var x = 0
        var y = 0
        while (view != null) {
            val background = view.background
            if (background != null) {
                if (background is ColorDrawable) {
                    solid = background.color ushr 24 == 0xFF
                    if (solid && views.isEmpty()) return NameContrast.brightness(background.color)
                } else if (background.bounds.isEmpty) {
                    return null
                }
                views.add(view)
                places.add(intArrayOf(x, y))
                if (solid) break
            }
            x += view.left
            y += view.top
            view = view.parent as? View
        }
        if (!solid && !list.isAttachedToWindow) return null
        if (list.width == 0 || list.height == 0) return null

        val image = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(image)
            canvas.drawColor(ThemeUi.color(list.context, BACKGROUND, DARK))
            canvas.scale(WIDTH.toFloat() / list.width, HEIGHT.toFloat() / list.height)
            var index = views.size - 1
            while (index >= 0) {
                val background = views[index].background
                if (background is ColorDrawable) {
                    canvas.drawColor(background.color)
                } else {
                    val place = places[index]
                    canvas.save()
                    canvas.translate(-place[0].toFloat(), -place[1].toFloat())
                    background.draw(canvas)
                    canvas.restore()
                }
                index--
            }
            val pixels = IntArray(WIDTH * HEIGHT)
            image.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
            var sum = 0.0
            for (pixel in pixels) sum += NameContrast.brightness(pixel)
            return sum / pixels.size
        } finally {
            image.recycle()
        }
    }

    private companion object {
        const val BACKGROUND = "colorBackgroundPrimary"

        /** Discord's dark theme's. */
        const val DARK = -0xc9c6c1

        const val WIDTH = 12
        const val HEIGHT = 20
        const val SOON_MS = 400L
    }
}
