package com.github.yutaplug.fixes.gifdownload

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random

/** Decodes what [GifWriter] writes with an independent, minimal GIF reader (the test classpath has no ImageIO). */
class GifWriterTest {
    private class Gif(val width: Int, val height: Int, val palette: IntArray, val frames: List<IntArray>, val delays: List<Int>)

    private fun write(width: Int, height: Int, frames: List<IntArray>): ByteArray {
        val out = ByteArrayOutputStream()
        val writer = GifWriter(out, width, height)
        for (frame in frames) writer.frame(frame, 8)
        writer.finish()
        return out.toByteArray()
    }

    private fun read(bytes: ByteArray): Gif {
        var p = 0
        fun u8() = bytes[p++].toInt() and 0xFF
        fun u16() = u8() or (u8() shl 8)
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        p = 6
        val width = u16()
        val height = u16()
        val flags = u8()
        p += 2
        val palette = IntArray(1 shl ((flags and 7) + 1)) { (u8() shl 16) or (u8() shl 8) or u8() }
        val frames = ArrayList<IntArray>()
        val delays = ArrayList<Int>()
        while (true) {
            when (u8()) {
                0x3B -> return Gif(width, height, palette, frames, delays)
                0x21 -> {
                    val label = u8()
                    if (label == 0xF9) {
                        p++ // block size
                        p++ // flags
                        delays.add(u16())
                        p += 2
                    } else {
                        while (true) {
                            val size = u8()
                            if (size == 0) break
                            p += size
                        }
                    }
                }
                0x2C -> {
                    p += 8
                    u8() // no local table
                    val minSize = u8()
                    val data = ByteArrayOutputStream()
                    while (true) {
                        val size = u8()
                        if (size == 0) break
                        data.write(bytes, p, size)
                        p += size
                    }
                    frames.add(lzwDecode(data.toByteArray(), minSize, width * height))
                }
                else -> throw AssertionError("Unexpected block at $p")
            }
        }
    }

    private fun lzwDecode(data: ByteArray, minSize: Int, count: Int): IntArray {
        val clear = 1 shl minSize
        val end = clear + 1
        val out = IntArray(count)
        var written = 0
        val prefix = IntArray(4096)
        val suffix = IntArray(4096)
        val length = IntArray(4096)
        for (i in 0..clear - 1) {
            suffix[i] = i
            length[i] = 1
        }
        var size = minSize + 1
        var next = end + 1
        var previous = -1
        var bits = 0
        var bitCount = 0
        var pos = 0
        val stack = IntArray(4097)
        while (true) {
            while (bitCount < size) {
                if (pos >= data.size) return out
                bits = bits or ((data[pos++].toInt() and 0xFF) shl bitCount)
                bitCount += 8
            }
            val code = bits and ((1 shl size) - 1)
            bits = bits ushr size
            bitCount -= size
            if (code == clear) {
                size = minSize + 1
                next = end + 1
                previous = -1
                continue
            }
            if (code == end) return out
            if (previous == -1) {
                out[written++] = code
                previous = code
                continue
            }
            // The string for code (or, for the code being defined right now, previous + its own first symbol).
            var depth = 0
            var c = if (code < next) code else previous
            while (c > end) {
                stack[depth++] = suffix[c]
                c = prefix[c]
            }
            stack[depth++] = c
            val first = c
            val start = written
            while (depth > 0) out[written++] = stack[--depth]
            if (code >= next) out[written++] = first
            check(start < written)
            if (next < 4096) {
                prefix[next] = previous
                suffix[next] = first
                length[next] = length[previous] + 1
                next++
                if (next == (1 shl size) && size < 12) size++
            }
            previous = code
        }
    }

    @Test
    fun solidColoursSurviveExactly() {
        val colours = intArrayOf(0x000000, 0xFFFFFF, 0xFF0000, 0x0000FF)
        val gif = read(write(40, 30, colours.map { c -> IntArray(40 * 30) { 0xFF shl 24 or c } }))
        assertEquals(40, gif.width)
        assertEquals(4, gif.frames.size)
        assertEquals(listOf(8, 8, 8, 8), gif.delays)
        for (i in 0..colours.size - 1) {
            for (pixel in gif.frames[i]) assertEquals(colours[i], gif.palette[pixel])
        }
    }

    @Test
    fun ownColorsAreKeptAndSeeThroughPixelsLeftOut() {
        // Four flat colours that the general palette doesn't have, and a see-through one.
        val drawn = intArrayOf(0xFF5865F2.toInt(), 0xFFFAA61A.toInt(), 0xFF23272A.toInt(), 0xFF99AAB5.toInt(), 0x40FFFFFF)
        val frames = List(3) { n -> IntArray(50 * 20) { drawn[(it / 7 + n) % drawn.size] } }
        val colors = GifColors()
        colors.count(frames[0])
        val out = ByteArrayOutputStream()
        val writer = GifWriter(out, 50, 20, colors)
        for (frame in frames) writer.frame(frame, 5)
        writer.finish()
        val gif = read(out.toByteArray())
        assertEquals(listOf(5, 5, 5), gif.delays)
        for (n in 0..2) {
            for (i in 0..frames[n].size - 1) {
                val index = gif.frames[n][i]
                if (frames[n][i] ushr 24 < 128) {
                    assertEquals(GifColors.CLEAR, index)
                } else {
                    assertTrue(index != GifColors.CLEAR)
                    assertEquals(frames[n][i] and 0xFFFFFF, gif.palette[index])
                }
            }
        }
    }

    @Test
    fun manyColorsAreMadeFewer() {
        // A gradient with far more than 255 colours, and a second frame with ones that weren't counted.
        val size = 256
        val gradient = IntArray(size * size) { (0xFF shl 24) or ((it % size) shl 16) or ((it / size) shl 8) or 0x40 }
        val other = IntArray(size * size) { (0xFF shl 24) or ((it % size) shl 16) or ((it / size) shl 8) or 0x60 }
        val colors = GifColors()
        colors.count(gradient)
        val out = ByteArrayOutputStream()
        val writer = GifWriter(out, size, size, colors)
        writer.frame(gradient, 5)
        writer.frame(other, 5)
        writer.finish()
        val gif = read(out.toByteArray())
        for (i in 0..gradient.size - 1) {
            for (frame in 0..1) {
                val expected = if (frame == 0) gradient[i] else other[i]
                val actual = gif.palette[gif.frames[frame][i]]
                for (shift in intArrayOf(16, 8, 0)) {
                    val diff = Math.abs(((expected shr shift) and 0xFF) - ((actual shr shift) and 0xFF))
                    assertTrue("pixel $i of frame $frame is off by $diff", diff <= 40)
                }
            }
        }
    }

    @Test
    fun emptyDrawingStillWrites() {
        val colors = GifColors()
        val out = ByteArrayOutputStream()
        val writer = GifWriter(out, 4, 4, colors)
        writer.frame(IntArray(16), 5)
        writer.finish()
        for (index in read(out.toByteArray()).frames[0]) assertEquals(GifColors.CLEAR, index)
    }

    @Test
    fun noisyFrameFillsTheCodeTableAndDecodes() {
        // Random pixels fill LZW's 4096-entry table many times over (12-bit codes, clear codes).
        val random = Random(7)
        val width = 300
        val height = 200
        val frame = IntArray(width * height) { 0xFF shl 24 or random.nextInt(0x1000000) }
        val gif = read(write(width, height, listOf(frame)))
        val decoded = gif.frames[0]
        for (i in 0..frame.size - 1) {
            val expected = frame[i]
            val actual = gif.palette[decoded[i]]
            for (shift in intArrayOf(16, 8, 0)) {
                val diff = Math.abs(((expected shr shift) and 0xFF) - ((actual shr shift) and 0xFF))
                // Within one palette step (dithering never goes further).
                assertTrue("pixel $i", diff <= 51)
            }
        }
    }
}
