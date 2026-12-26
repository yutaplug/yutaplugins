package com.github.yutaplug.fixes.voice

import java.io.ByteArrayOutputStream

/**
 * H265 in RTP (RFC 7798): whole NAL units, several in one packet (AP), or one spread over packets (FU). Discord
 * 126.21's voice engine doesn't know H265, so [split] doesn't give H265 back: it hides the frame in packets that are
 * H264 to the engine, which then hands the frame to the phone's decoder untouched. There [H265Decoder] takes it out
 * again ([unpack]).
 *
 * Every packet becomes H264 slices of its own: the slice's first bytes, which the engine reads, then a piece of the
 * frame. In the pieces each NAL unit comes after its length instead of a start code, written in bytes from 0x80 up, so
 * nothing in them looks like an H264 start code.
 */
internal object H265 : NalVideo {
    private const val AP = 48
    private const val FU = 49
    private const val FU_START = 0x80
    private const val FU_END = 0x40
    private const val VPS = 32
    private const val SPS = 33
    private const val AUD = 35
    private const val LENGTH_BYTES = 4
    private val START_CODE = byteArrayOf(0, 0, 0, 1)

    /** An H264 key frame slice and any other one: the NAL unit header, then first_mb 0, an I or P slice, PPS 0. */
    private val KEY_SLICE = byteArrayOf(0x65, 0xBF.toByte())
    private val SLICE = byteArrayOf(0x41, 0x9B.toByte())

    /** An H264 SPS (baseline, 1280x720) and PPS that parse. The real size is in the H265 frame, see [size]. */
    private val H264_SPS = BitWriter().apply {
        bits(0x67, 8)
        bits(66, 8)
        bits(0xE0, 8)
        bits(31, 8)
        ue(0) // SPS id
        ue(0) // frame number bits
        ue(2) // picture order count type
        ue(1) // reference frames
        bits(0, 1)
        ue(79) // width in macroblocks - 1
        ue(44) // height in macroblocks - 1
        bits(1, 1) // frames only
        bits(1, 1)
        bits(0, 1) // no cropping
        bits(0, 1) // no VUI
    }.finish()
    private val H264_PPS = BitWriter().apply {
        bits(0x68, 8)
        ue(0) // PPS id
        ue(0) // SPS id
        bits(0, 2)
        ue(0) // slice groups - 1
        ue(0)
        ue(0)
        bits(0, 3)
        ue(0) // QP, as signed 0
        ue(0)
        ue(0)
        bits(0, 3)
    }.finish()

    private fun typeAt(p: ByteArray, off: Int) = (Bytes.u8(p, off) ushr 1) and 0x3F

    override fun startsKeyFrame(p: Rtp.Parts): Boolean {
        val size = p.payloadEnd - p.payloadOff
        if (size < 2) return false
        var type = typeAt(p.packet, p.payloadOff)
        if (type == AP && size > 4) type = typeAt(p.packet, p.payloadOff + 4)
        return type == VPS || type == SPS || type == AUD
    }

    override fun join(packets: List<Rtp.Parts>): ByteArray? {
        val out = ByteArrayOutputStream()
        var inFragments = false
        for (part in packets) {
            val p = part.packet
            val off = part.payloadOff
            val end = part.payloadEnd
            if (end - off < 3) return null
            val type = typeAt(p, off)
            if (type != FU && inFragments) return null
            when {
                type < AP -> {
                    out.write(START_CODE, 0, 4)
                    out.write(p, off, end - off)
                }
                type == AP -> {
                    var at = off + 2
                    while (at < end) {
                        if (at + 2 > end) return null
                        val size = Bytes.u16(p, at)
                        at += 2
                        if (size < 2 || at + size > end) return null
                        out.write(START_CODE, 0, 4)
                        out.write(p, at, size)
                        at += size
                    }
                }
                type == FU -> {
                    if (end - off < 4) return null
                    val fu = Bytes.u8(p, off + 2)
                    val start = fu and FU_START != 0
                    if (start == inFragments) return null
                    if (start) {
                        out.write(START_CODE, 0, 4)
                        out.write((Bytes.u8(p, off) and 0x81) or ((fu and 0x3F) shl 1))
                        out.write(p, off + 1, 1)
                    }
                    out.write(p, off + 3, end - off - 3)
                    inFragments = fu and FU_END == 0
                }
                else -> return null
            }
        }
        return if (inFragments) null else out.toByteArray()
    }

    override fun split(packets: List<Rtp.Parts>, joinedSize: Int, frame: ByteArray): List<ByteArray>? {
        var key = false
        val body = ByteArrayOutputStream(frame.size + 16)
        eachNal(frame) { from, to ->
            val type = typeAt(frame, from)
            if (type >= 16 && type <= 23) key = true
            val size = to - from
            var shift = 21
            while (shift >= 0) {
                body.write(0x80 or ((size ushr shift) and 0x7F))
                shift -= 7
            }
            body.write(frame, from, size)
        }
        val bytes = body.toByteArray()
        val n = packets.size
        if (bytes.size < n) return null // an empty slice would drop a sequence number
        val out = ArrayList<ByteArray>(n)
        val slice = if (key) KEY_SLICE else SLICE
        var from = 0
        var i = 0
        while (i < n) {
            val size = (bytes.size - from) / (n - i)
            val nal = ByteArray(2 + size)
            nal[0] = slice[0]
            nal[1] = slice[1]
            System.arraycopy(bytes, from, nal, 2, size)
            from += size
            val payload = if (key && i == 0) stapA(H264_SPS, H264_PPS, nal) else nal
            out.add(packets[i].rebuild(payload, keepExtension = true))
            i++
        }
        return out
    }

    private fun stapA(vararg nals: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x78)
        for (nal in nals) {
            out.write(nal.size ushr 8)
            out.write(nal.size)
            out.write(nal, 0, nal.size)
        }
        return out.toByteArray()
    }

    /** The H265 frame in an H264 [frame] the engine put together from [split]'s packets, or null when it isn't one. */
    fun unpack(frame: ByteArray): ByteArray? {
        val body = ByteArrayOutputStream(frame.size)
        eachNal(frame) { from, to ->
            val header = frame[from]
            if ((header == KEY_SLICE[0] || header == SLICE[0]) && to - from > 2) body.write(frame, from + 2, to - from - 2)
        }
        val bytes = body.toByteArray()
        val out = ByteArrayOutputStream(bytes.size)
        var at = 0
        while (at < bytes.size) {
            if (at + LENGTH_BYTES > bytes.size) return null
            var size = 0
            var i = 0
            while (i < LENGTH_BYTES) {
                val b = Bytes.u8(bytes, at++)
                if (b and 0x80 == 0) return null
                size = (size shl 7) or (b and 0x7F)
                i++
            }
            if (size < 2 || at + size > bytes.size) return null
            out.write(START_CODE, 0, 4)
            out.write(bytes, at, size)
            at += size
        }
        return if (out.size() == 0) null else out.toByteArray()
    }

    /** Calls [use] with where each NAL unit of [frame] starts and ends. All start codes in it are 4 bytes long. */
    private inline fun eachNal(frame: ByteArray, use: (Int, Int) -> Unit) {
        var start = -1
        var i = 0
        while (i + 2 < frame.size) {
            if (frame[i + 2] > 1 || frame[i + 2] < 0) {
                i += 3
            } else if (frame[i].toInt() == 0 && frame[i + 1].toInt() == 0 && frame[i + 2].toInt() == 1) {
                if (start >= 0 && i - 1 > start) use(start, i - 1)
                start = i + 3
                i += 3
            } else {
                i++
            }
        }
        if (start >= 0 && frame.size > start) use(start, frame.size)
    }

    /** The picture's width and height from the SPS in [frame] (Annex B), or null without one. */
    fun size(frame: ByteArray): IntArray? {
        var found: IntArray? = null
        eachNal(frame) { from, to ->
            if (found == null && typeAt(frame, from) == SPS) found = readSize(frame, from + 2, to)
        }
        return found
    }

    private fun readSize(p: ByteArray, from: Int, to: Int): IntArray? = try {
        val r = BitReader(p, from, to)
        r.skip(4)
        val subLayers = r.bits(3)
        r.skip(1 + 96) // nesting, then the general profile, tier and level
        val present = IntArray(8)
        var i = 0
        while (i < subLayers) present[i++] = r.bits(2)
        if (subLayers > 0) r.skip(2 * (8 - subLayers))
        i = 0
        while (i < subLayers) {
            if (present[i] and 2 != 0) r.skip(88)
            if (present[i] and 1 != 0) r.skip(8)
            i++
        }
        r.ue()
        val chroma = r.ue()
        if (chroma == 3) r.skip(1)
        var width = r.ue()
        var height = r.ue()
        if (r.bits(1) == 1) {
            val unitX = if (chroma == 1 || chroma == 2) 2 else 1
            val unitY = if (chroma == 1) 2 else 1
            width -= unitX * (r.ue() + r.ue())
            height -= unitY * (r.ue() + r.ue())
        }
        if (width > 0 && height > 0 && width <= 8192 && height <= 8192) intArrayOf(width, height) else null
    } catch (e: IndexOutOfBoundsException) {
        null
    }

    /** Reads a NAL unit's bits, past the 0x03 bytes that keep start codes out of it. */
    private class BitReader(private val p: ByteArray, private var at: Int, private val end: Int) {
        private var bit = 0
        private var zeros = 0

        fun bits(count: Int): Int {
            var out = 0
            var i = 0
            while (i < count) {
                if (at >= end) throw IndexOutOfBoundsException()
                out = (out shl 1) or ((p[at].toInt() ushr (7 - bit)) and 1)
                if (++bit == 8) nextByte()
                i++
            }
            return out
        }

        private fun nextByte() {
            bit = 0
            zeros = if (p[at].toInt() == 0) zeros + 1 else 0
            at++
            if (zeros >= 2 && at < end && p[at].toInt() == 3) {
                at++
                zeros = 0
            }
        }

        fun skip(count: Int) {
            var i = 0
            while (i < count) {
                bits(1)
                i++
            }
        }

        fun ue(): Int {
            var length = 0
            while (bits(1) == 0) if (++length > 24) throw IndexOutOfBoundsException()
            return (1 shl length) - 1 + bits(length)
        }
    }
}

/** Writes bits and exp-Golomb numbers, for parameter sets. */
internal class BitWriter {
    private val out = ByteArrayOutputStream()
    private var current = 0
    private var used = 0

    fun bits(value: Int, count: Int) {
        var i = count - 1
        while (i >= 0) {
            current = (current shl 1) or ((value ushr i) and 1)
            if (++used == 8) {
                out.write(current)
                current = 0
                used = 0
            }
            i--
        }
    }

    fun ue(value: Int) {
        val length = 32 - Integer.numberOfLeadingZeros(value + 1)
        bits(0, length - 1)
        bits(value + 1, length)
    }

    /** Ends with the stop bit and fills up the last byte. */
    fun finish(): ByteArray {
        bits(1, 1)
        while (used != 0) bits(0, 1)
        return out.toByteArray()
    }
}
