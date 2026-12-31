package com.github.yutaplug.fixes.pictureupload

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import b.q.a.g
import b.q.a.j.a
import com.aliucord.Logger
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream

/**
 * Does the work of the crop screen's [task] again from the picture's file, so with all of its pixels. Only the part
 * that's needed is read, already made smaller, so a big photo doesn't take much memory.
 *
 * The task has where the shown copy ([a.b]) is on the screen ([a.d]), with its scale ([a.e]) and angle ([a.f]), and
 * the crop frame ([a.c]).
 */
internal class SharpCrop(private val task: a, private val logger: Logger) {
    private val shown = task.b
    private val frame = task.c

    /** The picture read from the file, or the shown copy, and where its pixels go in the result. */
    private class Piece(val picture: Bitmap, val toResult: Matrix)

    private var width = 0
    private var height = 0

    /** Writes the cropped picture and tells the task its size. */
    fun save() {
        val piece = try {
            fromFile()
        } catch (e: Throwable) {
            logger.warn("Cropping the shown copy, the file can't be read: $e")
            fromShown()
        }
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        // Repeats the last pixels at the picture's edges, so rounding never leaves a see-through line there.
        val shader = BitmapShader(piece.picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shader.setLocalMatrix(piece.toResult)
        paint.shader = shader
        Canvas(result).drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        if (piece.picture !== shown) piece.picture.recycle()

        // The file it's read from is often the one it's written to, so only now.
        val bytes = ByteArrayOutputStream()
        result.compress(task.i, task.j, bytes)
        result.recycle()
        val file = FileOutputStream(task.l)
        try {
            bytes.writeTo(file)
        } finally {
            file.close()
        }
        task.n = width
        task.o = height
    }

    private fun fromShown(): Piece {
        measure(1f)
        return Piece(shown, shownToResult())
    }

    private fun fromFile(): Piece {
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        BitmapFactory.decodeFile(task.k, bounds)
        val whole = RectF(0f, 0f, bounds.outWidth.toFloat(), bounds.outHeight.toFloat())
        check(!whole.isEmpty) { "not a picture" }

        // Turned like the crop screen turned the copy, going by the photo's EXIF data.
        val toResult = Matrix()
        val turned = (task.m as? g)?.a?.w?.exifInfo
        if (turned != null) {
            toResult.setRotate(turned.b.toFloat())
            toResult.postScale(turned.c.toFloat(), 1f)
        }
        val box = RectF()
        toResult.mapRect(box, whole)
        val stretch = box.width() / box.height() / (shown.width.toFloat() / shown.height)
        check(stretch > 0.98f && stretch < 1.02f) { "its shape is another than the copy's" }
        toResult.postTranslate(-box.left, -box.top)
        toResult.postScale(shown.width / box.width(), shown.height / box.height())

        val shrink = shrinkFor(measure(box.width() / shown.width))
        toResult.postConcat(shownToResult())

        val needed = RectF()
        val back = Matrix()
        check(toResult.invert(back)) { "no size" }
        back.mapRect(needed, RectF(0f, 0f, width.toFloat(), height.toFloat()))
        val part = Rect()
        needed.roundOut(part)
        // What's blended with the pixels at the edges.
        part.inset(-2 * shrink, -2 * shrink)
        check(part.intersect(0, 0, bounds.outWidth, bounds.outHeight)) { "outside of the picture" }

        val picture = when (bounds.outMimeType) {
            "image/jpeg" -> readPart { it.decodeRegion(part, shrunk(shrink)) }
            "image/png", "image/webp" -> readPart { readAveraged(it, part, shrink) }
            // Others are only read whole, the way the crop screen reads them.
            else -> {
                part.set(0, 0, bounds.outWidth, bounds.outHeight)
                var smaller = shrink
                while (bounds.outWidth.toLong() / smaller * (bounds.outHeight / smaller) > MOST_PIXELS) smaller *= 2
                BitmapFactory.decodeFile(task.k, shrunk(smaller))
            }
        }
        checkNotNull(picture) { "it can't be decoded" }
        toResult.preTranslate(part.left.toFloat(), part.top.toFloat())
        toResult.preScale(part.width().toFloat() / picture.width, part.height().toFloat() / picture.height)
        return Piece(picture, toResult)
    }

    /**
     * Sets the result's size: that of what's in the frame, unless Discord's limit is lower. [detail] is how many of the
     * file's pixels one of the shown copy's is. Returns how many times smaller the result is than what's in the frame.
     */
    private fun measure(detail: Float): Float {
        val across = frame.width() / task.e * detail
        val down = frame.height() / task.e * detail
        var fit = 1f
        if (task.g > 0 && task.h > 0) fit = Math.min(1f, Math.min(task.g / across, task.h / down))
        width = Math.max(1, Math.round(across * fit))
        height = Math.max(1, Math.round(down * fit))
        return 1 / fit
    }

    /** From the shown copy's pixels to the result's, by way of the screen. */
    private fun shownToResult(): Matrix {
        val matrix = Matrix()
        matrix.setScale(task.e, task.e)
        matrix.postRotate(task.f)
        val box = RectF(0f, 0f, shown.width.toFloat(), shown.height.toFloat())
        matrix.mapRect(box)
        matrix.postTranslate(task.d.left - box.left, task.d.top - box.top)
        matrix.postTranslate(-frame.left, -frame.top)
        matrix.postScale(width / frame.width(), height / frame.height())
        return matrix
    }

    private inline fun readPart(read: (BitmapRegionDecoder) -> Bitmap?): Bitmap? {
        @Suppress("DEPRECATION")
        val decoder = BitmapRegionDecoder.newInstance(task.k, false)
        try {
            return read(decoder)
        } finally {
            decoder.recycle()
        }
    }

    private fun shrunk(times: Int) = BitmapFactory.Options().apply { inSampleSize = times }

    /**
     * [part] made [shrink] times smaller. Android's decoder can only average the pixels of JPEGs while it reads them,
     * and skips some of a PNG's, so those are read in full, a few rows at a time, and halved until they're small enough.
     * Cuts [part] to what can be divided.
     */
    private fun readAveraged(decoder: BitmapRegionDecoder, part: Rect, shrink: Int): Bitmap? {
        if (shrink == 1) return decoder.decodeRegion(part, shrunk(1))
        part.right -= part.width() % shrink
        part.bottom -= part.height() % shrink
        val picture = Bitmap.createBitmap(part.width() / shrink, part.height() / shrink, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        val most = Math.max(1, ROWS_PIXELS / part.width() / shrink) * shrink
        var top = part.top
        while (top < part.bottom) {
            val bottom = Math.min(part.bottom, top + most)
            var rows = decoder.decodeRegion(Rect(part.left, top, part.right, bottom), shrunk(1)) ?: return null
            var left = shrink
            while (left > 1) {
                val half = Bitmap.createScaledBitmap(rows, rows.width / 2, rows.height / 2, true)
                rows.recycle()
                rows = half
                left /= 2
            }
            canvas.drawBitmap(rows, 0f, ((top - part.top) / shrink).toFloat(), null)
            rows.recycle()
            top = bottom
        }
        return picture
    }

    companion object {
        /** The most pixels a whole picture is read with: 64 MB. */
        private const val MOST_PIXELS = 16_000_000L

        /** How many pixels [readAveraged] reads at a time: 16 MB. */
        private const val ROWS_PIXELS = 4_000_000

        /**
         * How much smaller a picture can be read when the result is [times] smaller than it: by a power of two, and
         * never smaller than the result.
         */
        fun shrinkFor(times: Float): Int {
            var shrink = 1
            while (shrink * 2 <= times) shrink *= 2
            return shrink
        }
    }
}
