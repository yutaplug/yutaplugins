package com.github.yutaplug.fixes.spoilercorners

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.facebook.common.references.CloseableReference
import com.facebook.imagepipeline.bitmaps.PlatformBitmapFactory

/**
 * Blurs the tiny copy of a spoiler image in 126.21's image loader (Fresco's BasePostprocessor, `b.f.j.q.a`), on its
 * own threads, once per load. Stretched as it is, a [SpoilerPreview.WIDTH]-pixel picture shows its pixels as blocks,
 * so it's blurred, scaled up [SCALE] times with smoothing, and blurred again at that size: still only tens of
 * thousands of pixels.
 */
internal class SpoilerBlur : b.f.j.q.a() {
    // Named per blur strength: Fresco caches the result under this name.
    override fun getName(): String = "FixesSpoilerBlur2"

    override fun process(source: Bitmap, factory: PlatformBitmapFactory): CloseableReference<Bitmap> {
        val small = source.copy(Bitmap.Config.ARGB_8888, true)
        blur(small, SMALL_RADIUS)
        val width = small.width * SCALE
        val height = small.height * SCALE
        val result = factory.b(width, height, Bitmap.Config.ARGB_8888)
        val big = result.u()
        Canvas(big).drawBitmap(small, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        small.recycle()
        blur(big, BIG_RADIUS)
        return result
    }

    /** Box blur passes over [bitmap] in place; three passes come close to a gaussian blur. */
    private fun blur(bitmap: Bitmap, radius: Int) {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 2 || height < 2) return
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val spare = IntArray(pixels.size)
        var pass = 0
        while (pass++ < PASSES) {
            boxPass(pixels, spare, width, height, radius, horizontal = true)
            boxPass(spare, pixels, width, height, radius, horizontal = false)
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }

    /** One box blur pass along rows or columns, from [from] into [to]; edges repeat their last pixel. */
    private fun boxPass(from: IntArray, to: IntArray, width: Int, height: Int, radius: Int, horizontal: Boolean) {
        val lines = if (horizontal) height else width
        val length = if (horizontal) width else height
        val window = radius * 2 + 1
        var line = 0
        while (line < lines) {
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            // The window around the line's first pixel.
            var k = -radius
            while (k <= radius) {
                val p = from[index(line, clamp(k, length), width, horizontal)]
                a += p ushr 24
                r += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
                k++
            }
            var i = 0
            while (i < length) {
                to[index(line, i, width, horizontal)] =
                    ((a / window) shl 24) or ((r / window) shl 16) or ((g / window) shl 8) or (b / window)
                val leaving = from[index(line, clamp(i - radius, length), width, horizontal)]
                val entering = from[index(line, clamp(i + radius + 1, length), width, horizontal)]
                a += (entering ushr 24) - (leaving ushr 24)
                r += ((entering shr 16) and 0xFF) - ((leaving shr 16) and 0xFF)
                g += ((entering shr 8) and 0xFF) - ((leaving shr 8) and 0xFF)
                b += (entering and 0xFF) - (leaving and 0xFF)
                i++
            }
            line++
        }
    }

    private fun index(line: Int, at: Int, width: Int, horizontal: Boolean): Int =
        if (horizontal) line * width + at else at * width + line

    private fun clamp(at: Int, length: Int): Int = if (at < 0) 0 else if (at >= length) length - 1 else at

    private companion object {
        const val SMALL_RADIUS = 2
        const val SCALE = 4
        /** About two small pixels at the bigger size: blurry enough that only colors and shapes show, like desktop. */
        const val BIG_RADIUS = 8
        const val PASSES = 3
    }
}
