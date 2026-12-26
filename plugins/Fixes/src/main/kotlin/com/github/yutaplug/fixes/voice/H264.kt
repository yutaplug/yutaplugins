package com.github.yutaplug.fixes.voice

import java.io.ByteArrayOutputStream

/** A video format made of NAL units, as its frames travel in RTP packets. */
internal interface NalVideo {
    /** Whether [p] can only be the first packet of a key frame: it begins with parameter sets or a delimiter. */
    fun startsKeyFrame(p: Rtp.Parts): Boolean

    /** The frame [packets] make up, in order, as DAVE sees it. Null when they aren't whole NAL units. */
    fun join(packets: List<Rtp.Parts>): ByteArray?

    /**
     * As many packets as [packets] for the engine, with the decrypted [frame] in them: what [join] gave, [joinedSize]
     * bytes, without DAVE's footer. Null when it doesn't fit.
     */
    fun split(packets: List<Rtp.Parts>, joinedSize: Int, frame: ByteArray): List<ByteArray>?
}

/**
 * H264 in RTP (RFC 6184), the way WebRTC sends it: whole NAL units, several in one packet (STAP-A), or one spread over
 * packets (FU-A). DAVE encrypts the frame these make up, each NAL unit after a 4 byte start code, and puts its footer
 * after the last one.
 */
internal object H264 : NalVideo {
    private const val STAP_A = 24
    private const val FU_A = 28
    private const val FU_START = 0x80
    private const val FU_END = 0x40
    private val START_CODE = byteArrayOf(0, 0, 0, 1)

    private fun type(p: Rtp.Parts) = Bytes.u8(p.packet, p.payloadOff) and 0x1F

    override fun startsKeyFrame(p: Rtp.Parts): Boolean {
        var type = type(p)
        if (type == STAP_A && p.payloadEnd - p.payloadOff > 3) type = Bytes.u8(p.packet, p.payloadOff + 3) and 0x1F
        return type == 7 || type == 9
    }

    override fun join(packets: List<Rtp.Parts>): ByteArray? {
        val out = ByteArrayOutputStream()
        var inFragments = false
        for (part in packets) {
            val p = part.packet
            val off = part.payloadOff
            val end = part.payloadEnd
            if (end <= off) return null
            val type = type(part)
            if (type != FU_A && inFragments) return null
            when {
                type >= 1 && type < STAP_A -> {
                    out.write(START_CODE, 0, 4)
                    out.write(p, off, end - off)
                }
                type == STAP_A -> {
                    var at = off + 1
                    if (at >= end) return null
                    while (at < end) {
                        if (at + 2 > end) return null
                        val size = Bytes.u16(p, at)
                        at += 2
                        if (size == 0 || at + size > end) return null
                        out.write(START_CODE, 0, 4)
                        out.write(p, at, size)
                        at += size
                    }
                }
                type == FU_A -> {
                    if (end - off < 3) return null
                    val fu = Bytes.u8(p, off + 1)
                    val start = fu and FU_START != 0
                    if (start == inFragments) return null
                    if (start) {
                        out.write(START_CODE, 0, 4)
                        out.write((Bytes.u8(p, off) and 0xE0) or (fu and 0x1F))
                    }
                    out.write(p, off + 2, end - off - 2)
                    inFragments = fu and FU_END == 0
                }
                else -> return null
            }
        }
        return if (inFragments) null else out.toByteArray()
    }

    /** Only the last NAL unit gets shorter. Each packet of it keeps a byte, so no sequence number goes missing. */
    override fun split(packets: List<Rtp.Parts>, joinedSize: Int, frame: ByteArray): List<ByteArray>? {
        val shorter = shorten(packets, joinedSize - frame.size) ?: return null
        val out = ArrayList<ByteArray>(packets.size)
        var from = 0
        var i = 0
        while (i < packets.size) {
            val part = packets[i]
            val p = part.packet
            val off = part.payloadOff
            val size = part.payloadEnd - off - shorter[i]
            val payload = ByteArray(size)
            when (type(part)) {
                FU_A -> {
                    payload[0] = p[off]
                    payload[1] = p[off + 1]
                    if (Bytes.u8(p, off + 1) and FU_START != 0) from += 5 // the start code and the NAL unit's header
                    if (from + size - 2 > frame.size) return null
                    System.arraycopy(frame, from, payload, 2, size - 2)
                    from += size - 2
                }
                STAP_A -> {
                    payload[0] = p[off]
                    var at = 1
                    while (at < size) {
                        val nal = minOf(Bytes.u16(p, off + at), size - at - 2)
                        from += 4
                        if (nal < 1 || from + nal > frame.size) return null
                        Bytes.putU16(payload, at, nal)
                        System.arraycopy(frame, from, payload, at + 2, nal)
                        at += 2 + nal
                        from += nal
                    }
                }
                else -> {
                    from += 4
                    if (from + size > frame.size) return null
                    System.arraycopy(frame, from, payload, 0, size)
                    from += size
                }
            }
            out.add(part.rebuild(payload, keepExtension = true))
            i++
        }
        return if (from == frame.size) out else null
    }

    /** How many bytes each packet loses at its end so that together they lose [total], all from the last NAL unit. */
    private fun shorten(packets: List<Rtp.Parts>, total: Int): IntArray? {
        if (total < 0) return null
        val cuts = IntArray(packets.size)
        var left = total
        var i = packets.size - 1
        while (left > 0 && i >= 0) {
            val part = packets[i]
            val size = part.payloadEnd - part.payloadOff
            val fragment = type(part) == FU_A
            val spare = when {
                fragment -> size - 3 // FU indicator, FU header and a byte
                type(part) == STAP_A -> lastInStapA(part) - 1
                else -> size - 1
            }
            cuts[i] = minOf(left, spare)
            left -= cuts[i]
            // Only a NAL unit spread over packets goes on in the packet before.
            if (!fragment || Bytes.u8(part.packet, part.payloadOff + 1) and FU_START != 0) break
            i--
        }
        return if (left == 0) cuts else null
    }

    private fun lastInStapA(part: Rtp.Parts): Int {
        var at = part.payloadOff + 1
        var size = 0
        while (at + 2 <= part.payloadEnd) {
            size = Bytes.u16(part.packet, at)
            at += 2 + size
        }
        return size
    }
}

/**
 * Incoming H264 or H265 from the media server: like [IncomingVideo], frames are collected, DAVE-decrypted and handed on
 * whole. These packets don't say which one is a frame's first, so that's the one after the last packet of the frame
 * before. Server thread only.
 */
internal class IncomingNalVideo(
    private val format: NalVideo,
    private val decrypt: (Int, ByteArray) -> ByteArray?,
    private val now: () -> Long,
    private val deliver: (ByteArray) -> Unit,
) {
    private class Frame(val created: Long) {
        val packets = HashMap<Int, Rtp.Parts>()
        var end = -1
    }

    private class Source {
        val frames = LinkedHashMap<Long, Frame>()

        /** Sequence numbers of packets that end a frame, or carry only padding: a frame can start after them. */
        val ends = LinkedHashSet<Int>()
    }

    private val sources = HashMap<Int, Source>()

    var decoded = 0L
        private set
    var failed = 0L
        private set

    fun onPacket(parts: Rtp.Parts) {
        val p = parts.packet
        val source = sources.getOrPut(Rtp.ssrc(p)) { Source() }
        val seq = Bytes.u16(p, 2)
        if (parts.payloadOff == parts.payloadEnd) {
            deliver(parts.rebuild(ByteArray(0), keepExtension = true))
            ended(source, seq)
            return
        }
        val time = now()
        expire(source.frames, time)
        val timestamp = Bytes.u32(p, 4)
        val frame = source.frames.getOrPut(timestamp) { Frame(time) }
        if (frame.packets.containsKey(seq)) return
        frame.packets[seq] = parts
        val last = p[1].toInt() and 0x80 != 0 // the marker
        if (last) frame.end = seq
        tryComplete(source, timestamp, frame)
        if (last) ended(source, seq)
    }

    /** The frame after [seq] may have been waiting to know that it starts there. */
    private fun ended(source: Source, seq: Int) {
        source.ends.add(seq)
        if (source.ends.size > MAX_ENDS) source.ends.remove(source.ends.iterator().next())
        val next = (seq + 1) and 0xFFFF
        var timestamp = -1L
        for ((ts, frame) in source.frames) if (frame.end >= 0 && frame.packets.containsKey(next)) timestamp = ts
        source.frames[timestamp]?.let { tryComplete(source, timestamp, it) }
    }

    private fun tryComplete(source: Source, timestamp: Long, frame: Frame) {
        if (frame.end < 0) return
        val ordered = ArrayList<Rtp.Parts>(frame.packets.size)
        var seq = frame.end
        while (true) {
            ordered.add(frame.packets[seq] ?: break)
            seq = (seq - 1) and 0xFFFF
        }
        if (ordered.size < frame.packets.size) return // one in between is missing
        ordered.reverse()
        if (!source.ends.contains(seq) && !format.startsKeyFrame(ordered[0])) return
        source.frames.remove(timestamp)
        val joined = format.join(ordered)
        val plain = if (joined == null) null else decrypt(Rtp.ssrc(ordered[0].packet), joined)
        val packets = if (joined == null || plain == null) null else format.split(ordered, joined.size, plain)
        if (packets == null) {
            failed++
            return
        }
        for (packet in packets) deliver(packet)
        decoded++
    }

    private fun expire(frames: LinkedHashMap<Long, Frame>, time: Long) {
        val it = frames.values.iterator()
        while (it.hasNext()) {
            val frame = it.next()
            if (time - frame.created > 3000 || frames.size > 120) it.remove() else break
        }
    }

    private companion object {
        const val MAX_ENDS = 512
    }
}
