package com.github.yutaplug.fixes.voicemessages

import android.media.MediaFormat
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Puts the Opus encoder's packets into an Ogg file (RFC 7845) without Android's MediaMuxer: on some phones its Ogg
 * writer leaves the file empty, and Discord then refuses the upload ("file_size ... greater than or equal to 1").
 * Pages hold about a second of audio each; only the page being filled is kept in memory.
 */
internal class OggOpusWriter(file: File) {
    private val out = BufferedOutputStream(FileOutputStream(file), 16 * 1024)
    private val serial = (System.nanoTime() xor file.path.hashCode().toLong()).toInt()
    private var pageNumber = 0
    private var preSkip = DEFAULT_PRE_SKIP

    /** 48 kHz samples in the packets added so far. */
    private var samples = 0L
    private var packets = 0
    private val page = ByteArray(MAX_PAGE_DATA)
    private var pageSize = 0
    private val lacing = ByteArray(255)
    private var segments = 0
    private var pageSamples = 0
    private var packet = ByteArray(4 * 1024)
    private var closed = false

    /** Writes the two header pages; [format] is the encoder's output format. */
    fun start(format: MediaFormat) {
        preSkip = preSkipOf(format)
        val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
        head.put(ascii("OpusHead")).put(1.toByte()).put(1.toByte()).putShort(preSkip.toShort())
            .putInt(VoiceFormat.SAMPLE_RATE).putShort(0.toShort()).put(0.toByte())
        add(head.array(), 19)
        writePage(FLAG_FIRST, 0L)

        val vendor = ascii("Fixes")
        val tags = ByteBuffer.allocate(8 + 4 + vendor.size + 4).order(ByteOrder.LITTLE_ENDIAN)
        tags.put(ascii("OpusTags")).putInt(vendor.size).put(vendor).putInt(0)
        add(tags.array(), tags.capacity())
        writePage(0, 0L)
    }

    /** Adds one Opus packet: the encoder's output buffer, positioned at its data. */
    fun write(buffer: ByteBuffer, size: Int) {
        if (size <= 0) return
        if (packet.size < size) packet = ByteArray(size)
        buffer.get(packet, 0, size)
        val duration = samplesIn(packet, size)
        // Close the page before this packet when it's full, so the last page always has a packet to end the stream on.
        if (segments > 0 && (pageSamples >= VoiceFormat.SAMPLE_RATE || segments + size / 255 + 1 > 255 || pageSize + size > MAX_PAGE_DATA)) {
            writePage(0, preSkip + samples)
        }
        samples += duration
        pageSamples += duration
        packets++
        add(packet, size)
    }

    /** Ends the stream; [recorded] is how many samples went in, so the encoder's padding at the end is cut off. */
    fun finish(recorded: Long) {
        if (packets == 0) throw VoiceError("Nothing was recorded")
        writePage(FLAG_LAST, preSkip + Math.min(samples, recorded))
        closed = true
        out.close()
    }

    fun close() {
        if (closed) return
        closed = true
        try {
            out.close()
        } catch (_: Throwable) {
        }
    }

    private fun add(data: ByteArray, size: Int) {
        var left = size
        while (left >= 255) {
            lacing[segments++] = 255.toByte()
            left -= 255
        }
        lacing[segments++] = left.toByte()
        System.arraycopy(data, 0, page, pageSize, size)
        pageSize += size
    }

    private fun writePage(flags: Int, granule: Long) {
        val header = ByteBuffer.allocate(27 + segments).order(ByteOrder.LITTLE_ENDIAN)
        header.put(ascii("OggS")).put(0.toByte()).put(flags.toByte()).putLong(granule).putInt(serial)
            .putInt(pageNumber++).putInt(0).put(segments.toByte()).put(lacing, 0, segments)
        val bytes = header.array()
        val crc = crc(crc(0, bytes, bytes.size), page, pageSize)
        header.putInt(22, crc)
        out.write(bytes)
        out.write(page, 0, pageSize)
        pageSize = 0
        segments = 0
        pageSamples = 0
    }

    private companion object {
        const val FLAG_FIRST = 0x02
        const val FLAG_LAST = 0x04
        const val MAX_PAGE_DATA = 255 * 255

        /** libopus' lookahead at 48 kHz, for encoders that don't say. */
        const val DEFAULT_PRE_SKIP = 312

        /** Frame lengths in 48 kHz samples, by the TOC config's low two bits: SILK, then CELT. */
        val SILK_FRAMES = intArrayOf(480, 960, 1920, 2880)
        val CELT_FRAMES = intArrayOf(120, 240, 480, 960)

        /** Ogg's CRC-32: polynomial 0x04C11DB7, not reflected, starting at 0. */
        val CRC_TABLE = IntArray(256).also { table ->
            var n = 0
            while (n < 256) {
                var r = n shl 24
                var bit = 0
                while (bit++ < 8) r = if (r and 0x80000000.toInt() != 0) (r shl 1) xor 0x04C11DB7 else r shl 1
                table[n++] = r
            }
        }

        fun crc(start: Int, data: ByteArray, size: Int): Int {
            var crc = start
            var i = 0
            while (i < size) crc = (crc shl 8) xor CRC_TABLE[((crc ushr 24) xor (data[i++].toInt() and 0xFF)) and 0xFF]
            return crc
        }

        fun ascii(text: String) = text.toByteArray(Charsets.US_ASCII)

        /** How many 48 kHz samples one Opus packet decodes to, from its TOC byte (RFC 6716, section 3.1). */
        fun samplesIn(data: ByteArray, size: Int): Int {
            val toc = data[0].toInt() and 0xFF
            val config = toc shr 3
            val frame = if (config < 12) {
                SILK_FRAMES[config and 3]
            } else if (config < 16) {
                if (config and 1 == 0) 480 else 960
            } else {
                CELT_FRAMES[config and 3]
            }
            val frames = when (toc and 3) {
                0 -> 1
                3 -> if (size > 1) data[1].toInt() and 0x3F else 0
                else -> 2
            }
            return frame * frames
        }

        /** The pre-skip from the encoder's own OpusHead (csd-0), or its codec delay in nanoseconds (csd-1). */
        fun preSkipOf(format: MediaFormat): Int {
            try {
                val head = if (format.containsKey("csd-0")) format.getByteBuffer("csd-0") else null
                if (head != null && head.remaining() >= 12) {
                    val view = head.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                    val start = view.position()
                    val magic = ascii("OpusHead")
                    var same = true
                    var i = 0
                    while (i < 8) {
                        if (view.get(start + i) != magic[i]) same = false
                        i++
                    }
                    if (same) return view.getShort(start + 10).toInt() and 0xFFFF
                }
                val delay = if (format.containsKey("csd-1")) format.getByteBuffer("csd-1") else null
                if (delay != null && delay.remaining() >= 8) {
                    val view = delay.duplicate().order(ByteOrder.nativeOrder())
                    val nanos = view.getLong(view.position())
                    if (nanos > 0 && nanos < 1_000_000_000L) return (nanos * VoiceFormat.SAMPLE_RATE / 1_000_000_000L).toInt()
                }
            } catch (_: Throwable) {
            }
            return DEFAULT_PRE_SKIP
        }
    }
}
