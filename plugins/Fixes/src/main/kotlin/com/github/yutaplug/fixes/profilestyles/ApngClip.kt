package com.github.yutaplug.fixes.profilestyles

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/**
 * An animated PNG, split into one small PNG per frame. 126.21's own APNG decoder keeps every frame decoded in memory
 * (a profile effect's 450×880 frames, dozens of them, would take tens of megabytes), so frames are decoded one at a
 * time by [ApngPlayback] instead. A plain PNG is a clip of one frame.
 */
internal class ApngClip private constructor(
    val width: Int,
    val height: Int,
    val frames: List<Frame>,
    /** How many times it plays; 0 is forever. */
    val plays: Int,
) {
    class Frame(
        val png: ByteArray,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val delayMs: Int,
        val dispose: Int,
        val blend: Int,
    )

    companion object {
        private val SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

        const val DISPOSE_NONE = 0
        const val DISPOSE_BACKGROUND = 1
        const val DISPOSE_PREVIOUS = 2
        const val BLEND_SOURCE = 0

        fun read(bytes: ByteArray): ApngClip? {
            if (bytes.size < 8 + 25) return null
            var i = 0
            while (i < 8) {
                if (bytes[i] != SIGNATURE[i]) return null
                i++
            }
            var header: ByteArray? = null
            var plays = 0
            var animated = false
            val shared = ByteArrayOutputStream()
            val frames = ArrayList<Frame>()
            var control: IntArray? = null
            var data = ByteArrayOutputStream()
            var seenImage = false

            fun finish() {
                val c = control ?: return
                val ihdr = header ?: return
                frames.add(Frame(png(ihdr, c[0], c[1], shared.toByteArray(), data.toByteArray()), c[2], c[3], c[0], c[1], c[4], c[5], c[6]))
                control = null
                data = ByteArrayOutputStream()
            }

            var at = 8
            while (at + 12 <= bytes.size) {
                val length = int(bytes, at)
                if (length < 0 || at + 12 + length > bytes.size) break
                val type = String(bytes, at + 4, 4, Charsets.US_ASCII)
                val start = at + 8
                when (type) {
                    "IHDR" -> header = bytes.copyOfRange(start, start + length)
                    "acTL" -> {
                        animated = true
                        plays = int(bytes, start + 4)
                    }
                    "fcTL" -> {
                        finish()
                        val num = short(bytes, start + 20)
                        val den = short(bytes, start + 22).let { if (it == 0) 100 else it }
                        control = intArrayOf(
                            int(bytes, start + 4), int(bytes, start + 8), int(bytes, start + 12), int(bytes, start + 16),
                            Math.max(10, num * 1000 / den), bytes[start + 24].toInt(), bytes[start + 25].toInt(),
                        )
                    }
                    "IDAT" -> {
                        seenImage = true
                        // Without a frame control before it, the default image isn't part of the animation.
                        if (control != null) data.write(bytes, start, length)
                    }
                    "fdAT" -> {
                        seenImage = true
                        data.write(bytes, start + 4, length - 4)
                    }
                    "IEND" -> {}
                    else -> if (!seenImage) shared.write(bytes, at, length + 12)
                }
                at += 12 + length
            }
            finish()
            val ihdr = header ?: return null
            val width = int(ihdr, 0)
            val height = int(ihdr, 4)
            if (!animated || frames.isEmpty()) {
                return ApngClip(width, height, listOf(Frame(bytes, 0, 0, width, height, 0, DISPOSE_NONE, BLEND_SOURCE)), 1)
            }
            return ApngClip(width, height, frames, plays)
        }

        private fun png(ihdr: ByteArray, width: Int, height: Int, shared: ByteArray, data: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(data.size + shared.size + 64)
            out.write(SIGNATURE)
            val header = ihdr.copyOf()
            put(header, 0, width)
            put(header, 4, height)
            chunk(out, "IHDR", header)
            out.write(shared)
            chunk(out, "IDAT", data)
            chunk(out, "IEND", ByteArray(0))
            return out.toByteArray()
        }

        private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
            val head = ByteArray(4)
            put(head, 0, data.size)
            out.write(head)
            val name = type.toByteArray(Charsets.US_ASCII)
            out.write(name)
            out.write(data)
            val crc = CRC32()
            crc.update(name)
            crc.update(data)
            put(head, 0, crc.value.toInt())
            out.write(head)
        }

        private fun int(b: ByteArray, at: Int) =
            (b[at].toInt() and 255 shl 24) or (b[at + 1].toInt() and 255 shl 16) or
                (b[at + 2].toInt() and 255 shl 8) or (b[at + 3].toInt() and 255)

        private fun short(b: ByteArray, at: Int) = (b[at].toInt() and 255 shl 8) or (b[at + 1].toInt() and 255)

        private fun put(b: ByteArray, at: Int, value: Int) {
            b[at] = (value ushr 24).toByte()
            b[at + 1] = (value ushr 16).toByte()
            b[at + 2] = (value ushr 8).toByte()
            b[at + 3] = value.toByte()
        }
    }
}

/**
 * Plays an [ApngClip] into one bitmap, a frame at a time, at [scale] times the clip's size. Used from one
 * background thread; [publish] hands the finished frame to the view through two alternating copies, so the view
 * never draws a frame that is still being composed.
 */
internal class ApngPlayback(private val clip: ApngClip, scale: Float) {
    private val scale = Math.max(0.05f, scale)
    private val work = Bitmap.createBitmap(size(clip.width), size(clip.height), Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(work).apply { scale(this@ApngPlayback.scale, this@ApngPlayback.scale) }
    private val pixels = Canvas(work)
    private val shown = arrayOf(
        Bitmap.createBitmap(work.width, work.height, Bitmap.Config.ARGB_8888),
        Bitmap.createBitmap(work.width, work.height, Bitmap.Config.ARGB_8888),
    )
    private var nextShown = 0
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val clear = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(PorterDuff.Mode.CLEAR) }

    private var index = -1
    private var played = 0
    private var undo: (() -> Unit)? = null

    /** The last finished frame, for the view to draw; null before the first. */
    @Volatile var frame: Bitmap? = null
        private set

    private fun size(clipSize: Int) = Math.max(1, Math.ceil((clipSize * scale).toDouble()).toInt())

    /** Back to before the first frame. */
    fun reset() {
        pixels.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        index = -1
        played = 0
        undo = null
        frame = null
    }

    /** Draws the next frame and returns how long it shows, or -1 once a clip that doesn't repeat has ended. */
    fun advance(): Int {
        val count = clip.frames.size
        if (index == count - 1) {
            // The last frame stays once the clip has played as many times as it asks.
            val done = played + 1
            if (count == 1 || (clip.plays != 0 && done >= clip.plays)) return -1
            // Starting over: the frame on screen stays until the next one is ready.
            pixels.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            index = -1
            undo = null
            played = done
        }
        undo?.invoke()
        undo = null
        index = (index + 1) % count
        val f = clip.frames[index]
        val area = RectF(f.x.toFloat(), f.y.toFloat(), (f.x + f.width).toFloat(), (f.y + f.height).toFloat())
        var dispose = f.dispose
        if (dispose == ApngClip.DISPOSE_PREVIOUS && index == 0) dispose = ApngClip.DISPOSE_BACKGROUND
        when (dispose) {
            ApngClip.DISPOSE_BACKGROUND -> undo = { canvas.drawRect(area, clear) }
            ApngClip.DISPOSE_PREVIOUS -> {
                val r = pixelArea(area)
                if (r.width() > 0 && r.height() > 0) {
                    val saved = Bitmap.createBitmap(work, r.left, r.top, r.width(), r.height())
                    undo = {
                        pixels.drawRect(r, clear)
                        pixels.drawBitmap(saved, r.left.toFloat(), r.top.toFloat(), null)
                        saved.recycle()
                    }
                }
            }
        }
        if (f.blend == ApngClip.BLEND_SOURCE) canvas.drawRect(area, clear)
        val options = BitmapFactory.Options()
        // A frame shown at half its size or less is decoded smaller, which is also faster.
        var sample = 1
        while (scale * sample * 2 <= 1f) sample *= 2
        options.inSampleSize = sample
        val image = try {
            BitmapFactory.decodeByteArray(f.png, 0, f.png.size, options)
        } catch (_: Throwable) {
            null
        }
        if (image != null) {
            canvas.drawBitmap(image, null, area, paint)
            image.recycle()
        }
        publish()
        return f.delayMs
    }

    private fun pixelArea(area: RectF): Rect {
        val r = Rect(
            Math.floor((area.left * scale).toDouble()).toInt(), Math.floor((area.top * scale).toDouble()).toInt(),
            Math.ceil((area.right * scale).toDouble()).toInt(), Math.ceil((area.bottom * scale).toDouble()).toInt(),
        )
        r.left = Math.max(0, r.left)
        r.top = Math.max(0, r.top)
        r.right = Math.min(work.width, r.right)
        r.bottom = Math.min(work.height, r.bottom)
        return r
    }

    private fun publish() {
        val target = shown[nextShown]
        nextShown = 1 - nextShown
        val copy = Canvas(target)
        copy.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        copy.drawBitmap(work, 0f, 0f, null)
        frame = target
    }

    fun release() {
        frame = null
        work.recycle()
        shown[0].recycle()
        shown[1].recycle()
    }
}
