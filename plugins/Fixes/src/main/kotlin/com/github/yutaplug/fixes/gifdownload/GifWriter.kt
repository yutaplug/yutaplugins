package com.github.yutaplug.fixes.gifdownload

import java.io.OutputStream

/**
 * Writes an animated GIF (GIF89a, looping) frame by frame. All frames share one 252-colour palette (6 levels
 * of red, 7 of green, 6 of blue) with ordered dithering: no per-frame colour analysis, so it's quick, and the
 * file needs only one colour table. With [colors], the frames use those instead, without dithering, and pixels that are
 * mostly see-through are left out.
 */
internal class GifWriter(
    private val out: OutputStream,
    private val width: Int,
    private val height: Int,
    private val colors: GifColors? = null,
) {
    private val indices = ByteArray(width * height)
    private val lzw = Lzw(out)

    init {
        require(width >= 1 && width <= 65535 && height >= 1 && height <= 65535)
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        word(width)
        word(height)
        out.write(0xF7) // A global colour table of 256 entries, 8 bits per channel.
        out.write(0)
        out.write(0)
        val own = colors?.palette()
        var i = 0
        while (i < 256) {
            if (own != null) {
                out.write(own[i] shr 16)
                out.write(own[i] shr 8)
                out.write(own[i])
            } else if (i < 252) {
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
        if (colors == null) {
            dither(pixels)
        } else {
            var i = 0
            while (i < pixels.size) {
                indices[i] = colors.indexOf(pixels[i]).toByte()
                i++
            }
        }
        // Graphic control: how to make room for the next frame (keep this one, or clear it when it can be see-through),
        // whether a colour is see-through, the delay, and which colour that is.
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, if (colors == null) 0x04 else 0x09))
        word(Math.min(65535, Math.max(2, delay)))
        out.write(if (colors == null) 0 else GifColors.CLEAR)
        out.write(0)
        // Image descriptor: the whole canvas, global colour table.
        out.write(0x2C)
        word(0)
        word(0)
        word(width)
        word(height)
        out.write(0)
        lzw.encode(indices)
    }

    private fun dither(pixels: IntArray) {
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

        /** Each known string's code: its key (prefix code and next index) in the upper 20 bits, its code below. */
        private val table = IntArray(TABLE_SIZE)

        /** Where [key] is in the table, or the free place (0) for it. */
        private fun placeOf(key: Int): Int {
            var place = (key * -1640531527) ushr 19
            while (table[place] != 0 && table[place] ushr 12 != key) place = (place + 1) and (TABLE_SIZE - 1)
            return place
        }

        fun encode(data: ByteArray) {
            val clear = 256
            val end = 257
            out.write(8) // Minimum code size.
            table.fill(0)
            packed = 0
            packedCount = 0
            var next = 258
            var size = 9
            emit(clear, size)
            var prefix = data[0].toInt() and 0xFF
            var i = 0
            while (++i < data.size) {
                val c = data[i].toInt() and 0xFF
                val key = (prefix shl 8) or c
                val place = placeOf(key)
                if (table[place] != 0) {
                    prefix = table[place] and 0xFFF
                    continue
                }
                emit(prefix, size)
                if (next < 4096) {
                    table[place] = (key shl 12) or next++
                    if (next > (1 shl size) && size < 12) size++
                } else {
                    // The table is full: start over.
                    emit(clear, size)
                    table.fill(0)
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

        private companion object {
            /** Twice as many places as codes; [placeOf] makes 13-bit places. */
            const val TABLE_SIZE = 1 shl 13
        }
    }
}
