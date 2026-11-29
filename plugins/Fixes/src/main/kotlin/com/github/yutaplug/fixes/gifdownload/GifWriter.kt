package com.github.yutaplug.fixes.gifdownload

import java.io.OutputStream

/**
 * Writes an animated GIF (GIF89a, looping) frame by frame. All frames share one 252-colour palette (6 levels
 * of red, 7 of green, 6 of blue) with ordered dithering: no per-frame colour analysis, so it's quick, and the
 * file needs only one colour table.
 */
internal class GifWriter(private val out: OutputStream, private val width: Int, private val height: Int) {
    private val indices = ByteArray(width * height)

    init {
        require(width >= 1 && width <= 65535 && height >= 1 && height <= 65535)
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        word(width)
        word(height)
        out.write(0xF7) // A global colour table of 256 entries, 8 bits per channel.
        out.write(0)
        out.write(0)
        var i = 0
        while (i < 256) {
            if (i < 252) {
                out.write(level(i / 42, 6))
                out.write(level(i / 6 % 7, 7))
                out.write(level(i % 6, 6))
            } else {
                out.write(0)
                out.write(0)
                out.write(0)
            }
            i++
        }
        // Loop forever (NETSCAPE2.0 application extension).
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 11))
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(3, 1, 0, 0, 0))
    }

    /** One frame of ARGB [pixels], shown for [delay] hundredths of a second. */
    fun frame(pixels: IntArray, delay: Int) {
        require(pixels.size == width * height)
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                val i = y * width + x
                val color = pixels[i]
                val bias = BAYER[(y and 3) * 4 + (x and 3)]
                val r = quantize((color shr 16) and 0xFF, 6, bias)
                val g = quantize((color shr 8) and 0xFF, 7, bias)
                val b = quantize(color and 0xFF, 6, bias)
                indices[i] = (r * 42 + g * 6 + b).toByte()
                x++
            }
            y++
        }
        // Graphic control: no transparency, replace the previous frame, the delay.
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0x04))
        word(Math.min(65535, Math.max(2, delay)))
        out.write(0)
        out.write(0)
        // Image descriptor: the whole canvas, global colour table.
        out.write(0x2C)
        word(0)
        word(0)
        word(width)
        word(height)
        out.write(0)
        Lzw(out).encode(indices)
    }

    fun finish() {
        out.write(0x3B)
        out.flush()
    }

    private fun word(value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
    }

    private companion object {
        /** 4x4 ordered dither thresholds, centred on 0, in 1/16 of a colour step. */
        val BAYER = intArrayOf(-8, 0, -6, 2, 4, -4, 6, -2, -5, 3, -7, 1, 7, -1, 5, -3)

        fun level(step: Int, levels: Int): Int = step * 255 / (levels - 1)

        fun quantize(value: Int, levels: Int, bias: Int): Int {
            val scaled = value * (levels - 1) * 16 / 255 + bias
            return Math.min(levels - 1, Math.max(0, (scaled + 8) / 16))
        }
    }

    /** GIF's variable-width LZW, with 8-bit codes for the colour indices. */
    private class Lzw(private val out: OutputStream) {
        private val block = ByteArray(255)
        private var blockSize = 0
        private var packed = 0
        private var packedCount = 0

        fun encode(data: ByteArray) {
            val clear = 256
            val end = 257
            out.write(8) // Minimum code size.
            val table = HashMap<Int, Int>()
            var next = 258
            var size = 9
            emit(clear, size)
            var prefix = data[0].toInt() and 0xFF
            var i = 0
            while (++i < data.size) {
                val c = data[i].toInt() and 0xFF
                val key = (prefix shl 8) or c
                val code = table[key]
                if (code != null) {
                    prefix = code
                    continue
                }
                emit(prefix, size)
                if (next < 4096) {
                    table[key] = next++
                    if (next > (1 shl size) && size < 12) size++
                } else {
                    // The table is full: start over.
                    emit(clear, size)
                    table.clear()
                    next = 258
                    size = 9
                }
                prefix = c
            }
            emit(prefix, size)
            emit(end, size)
            if (packedCount > 0) byte(packed and 0xFF)
            if (blockSize > 0) flushBlock()
            out.write(0) // Block terminator.
        }

        private fun emit(code: Int, size: Int) {
            packed = packed or (code shl packedCount)
            packedCount += size
            while (packedCount >= 8) {
                byte(packed and 0xFF)
                packed = packed ushr 8
                packedCount -= 8
            }
        }

        private fun byte(value: Int) {
            block[blockSize++] = value.toByte()
            if (blockSize == 255) flushBlock()
        }

        private fun flushBlock() {
            out.write(blockSize)
            out.write(block, 0, blockSize)
            blockSize = 0
        }
    }
}
