package com.github.yutaplug.fixes.gifdownload

/**
 * Up to 255 colours picked for one drawing (median cut), and one see-through one. Drawn stickers have large areas of
 * one colour, which [GifWriter]'s general palette would fill with dither dots. Give it a few frames with [count],
 * then ask for colours with [indexOf].
 */
internal class GifColors {
    // One bucket for each colour with 5 bits per channel.
    private val counts = IntArray(BUCKETS)
    private val reds = LongArray(BUCKETS)
    private val greens = LongArray(BUCKETS)
    private val blues = LongArray(BUCKETS)

    /** The colour of each bucket, or -1 when it isn't known yet. Null until the colours are picked. */
    private var picked: ShortArray? = null

    /** 256 RGB colours; the last is the see-through one. */
    private val palette = IntArray(256)
    private var size = 0

    fun count(pixels: IntArray) {
        for (pixel in pixels) {
            if (isClear(pixel)) continue
            val bucket = bucketOf(pixel)
            counts[bucket]++
            reds[bucket] += ((pixel shr 16) and 0xFF).toLong()
            greens[bucket] += ((pixel shr 8) and 0xFF).toLong()
            blues[bucket] += (pixel and 0xFF).toLong()
        }
        picked = null
    }

    fun palette(): IntArray {
        pick()
        return palette
    }

    fun indexOf(pixel: Int): Int {
        if (isClear(pixel)) return CLEAR
        val known = picked ?: pick()
        val bucket = bucketOf(pixel)
        val index = known[bucket].toInt()
        if (index >= 0) return index
        // A colour that wasn't in the counted frames.
        val near = nearest(pixel)
        known[bucket] = near.toShort()
        return near
    }

    private fun pick(): ShortArray {
        picked?.let { return it }
        val result = ShortArray(BUCKETS)
        result.fill(-1)
        var used = 0
        for (count in counts) if (count > 0) used++
        val buckets = IntArray(used)
        var at = 0
        var bucket = 0
        while (bucket < BUCKETS) {
            if (counts[bucket] > 0) buckets[at++] = bucket
            bucket++
        }
        val boxes = ArrayList<Box>()
        if (used > 0) boxes.add(Box(buckets))
        while (boxes.size < CLEAR) {
            var widest: Box? = null
            for (box in boxes) if (box.spread > 0 && (widest == null || box.weight > widest.weight)) widest = box
            if (widest == null) break
            boxes.remove(widest)
            widest.split(boxes)
        }
        palette.fill(0)
        size = boxes.size
        var index = 0
        while (index < size) {
            var pixels = 0L
            var red = 0L
            var green = 0L
            var blue = 0L
            for (each in boxes[index].buckets) {
                pixels += counts[each]
                red += reds[each]
                green += greens[each]
                blue += blues[each]
                result[each] = index.toShort()
            }
            palette[index] = ((red / pixels).toInt() shl 16) or ((green / pixels).toInt() shl 8) or (blue / pixels).toInt()
            index++
        }
        picked = result
        return result
    }

    private fun nearest(pixel: Int): Int {
        var best = 0
        var bestDistance = Int.MAX_VALUE
        var index = 0
        while (index < size) {
            val color = palette[index]
            val red = ((pixel shr 16) and 0xFF) - ((color shr 16) and 0xFF)
            val green = ((pixel shr 8) and 0xFF) - ((color shr 8) and 0xFF)
            val blue = (pixel and 0xFF) - (color and 0xFF)
            val distance = red * red + green * green + blue * blue
            if (distance < bestDistance) {
                bestDistance = distance
                best = index
            }
            index++
        }
        return best
    }

    /** Buckets that share a colour. */
    private inner class Box(val buckets: IntArray) {
        /** How far apart its colours are in [channel] (a shift: 10 red, 5 green, 0 blue), where they differ most. */
        val spread: Int
        private val channel: Int

        /** Which box to split next: the one where most pixels are the most wrong. */
        val weight: Long

        init {
            var widest = 0
            var widestChannel = 10
            var shift = 10
            while (shift >= 0) {
                var low = 31
                var high = 0
                for (bucket in buckets) {
                    val value = (bucket shr shift) and 31
                    low = Math.min(low, value)
                    high = Math.max(high, value)
                }
                if (high - low > widest) {
                    widest = high - low
                    widestChannel = shift
                }
                shift -= 5
            }
            spread = widest
            channel = widestChannel
            var pixels = 0L
            for (bucket in buckets) pixels += counts[bucket]
            weight = pixels * widest * widest
        }

        /** Two boxes with about as many pixels each. Only when [spread] isn't 0, so neither is empty. */
        fun split(into: MutableList<Box>) {
            val perValue = LongArray(32)
            var total = 0L
            for (bucket in buckets) {
                perValue[(bucket shr channel) and 31] += counts[bucket].toLong()
                total += counts[bucket]
            }
            var high = 31
            while (perValue[high] == 0L) high--
            var last = 0
            while (perValue[last] == 0L) last++
            var below = perValue[last]
            while (below < total / 2 && last + 1 < high) below += perValue[++last]
            into.add(Box(buckets.filter { ((it shr channel) and 31) <= last }.toIntArray()))
            into.add(Box(buckets.filter { ((it shr channel) and 31) > last }.toIntArray()))
        }
    }

    companion object {
        /** The see-through colour's index. */
        const val CLEAR = 255
        private const val BUCKETS = 1 shl 15

        private fun isClear(pixel: Int) = (pixel ushr 24) < 128

        private fun bucketOf(pixel: Int) = ((pixel shr 9) and 0x7C00) or ((pixel shr 6) and 0x3E0) or ((pixel shr 3) and 0x1F)
    }
}
