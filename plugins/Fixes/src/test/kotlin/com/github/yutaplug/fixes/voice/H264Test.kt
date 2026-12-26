package com.github.yutaplug.fixes.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class H264Test {
    private val delivered = ArrayList<ByteArray>()
    private var time = 0L

    /** Stands in for DAVE: takes the footer off and turns the last NAL unit's bytes back. */
    private val receiver = IncomingNalVideo(H264, { _, f -> if (f[f.size - 1] == FOOTER) f.copyOf(f.size - FOOTER_BYTES) else null }, { time }) {
        delivered.add(it)
    }

    private fun packet(seq: Int, timestamp: Int, marker: Boolean, payload: ByteArray): Rtp.Parts {
        val p = ByteArray(12 + payload.size)
        p[0] = 0x80.toByte()
        p[1] = ((if (marker) 0x80 else 0) or 101).toByte()
        Bytes.putU16(p, 2, seq)
        Bytes.putU32(p, 4, timestamp.toLong())
        Bytes.putU32(p, 8, 7L)
        System.arraycopy(payload, 0, p, 12, payload.size)
        return Rtp.parse(p)!!
    }

    private fun nal(header: Int, size: Int): ByteArray {
        val out = ByteArray(size)
        out[0] = header.toByte()
        var i = 1
        while (i < size) {
            out[i] = (i % 90 + 10).toByte()
            i++
        }
        return out
    }

    private fun stapA(vararg nals: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x78)
        for (n in nals) {
            out.write(n.size ushr 8)
            out.write(n.size)
            out.write(n, 0, n.size)
        }
        return out.toByteArray()
    }

    private fun fuA(nal: ByteArray, chunk: Int): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var at = 1
        while (at < nal.size) {
            val size = Math.min(chunk, nal.size - at)
            val type = nal[0].toInt() and 0x1F
            val flags = (if (at == 1) 0x80 else 0) or (if (at + size == nal.size) 0x40 else 0)
            val p = ByteArray(2 + size)
            p[0] = ((nal[0].toInt() and 0xE0) or 28).toByte()
            p[1] = (flags or type).toByte()
            System.arraycopy(nal, at, p, 2, size)
            out.add(p)
            at += size
        }
        return out
    }

    private fun footer() = ByteArray(FOOTER_BYTES) { FOOTER }

    private fun annexB(vararg nals: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (n in nals) {
            out.write(byteArrayOf(0, 0, 0, 1), 0, 4)
            out.write(n, 0, n.size)
        }
        return out.toByteArray()
    }

    private fun joinDelivered(): ByteArray? {
        val parts = ArrayList<Rtp.Parts>()
        for (p in delivered) parts.add(Rtp.parse(p)!!)
        return H264.join(parts)
    }

    private val sps = nal(0x67, 20)
    private val pps = nal(0x68, 6)
    private val idr = nal(0x65, 3000)

    /** A key frame as it's sent: SPS and PPS together, then the picture with the footer over several packets. */
    private fun keyFrame(first: Int, timestamp: Int, chunk: Int = 1100): List<Rtp.Parts> {
        val out = ArrayList<Rtp.Parts>()
        out.add(packet(first, timestamp, false, stapA(sps, pps)))
        val pieces = fuA(idr + footer(), chunk)
        var i = 0
        while (i < pieces.size) {
            out.add(packet((first + 1 + i) and 0xFFFF, timestamp, i == pieces.size - 1, pieces[i]))
            i++
        }
        return out
    }

    @Test
    fun keyFrameLosesOnlyTheFooter() {
        val packets = keyFrame(100, 1)
        for (p in packets) receiver.onPacket(p)
        assertEquals(1L, receiver.decoded)
        assertEquals(packets.size, delivered.size)
        assertArrayEquals(annexB(sps, pps, idr), joinDelivered())
    }

    @Test
    fun footerInAPacketOfItsOwnKeepsThatPacket() {
        // 2999 bytes after the header: two packets of 1499, so the last one only has a byte and the footer.
        val packets = keyFrame(100, 1, chunk = 1499)
        for (p in packets) receiver.onPacket(p)
        assertEquals(packets.size, delivered.size)
        assertArrayEquals(annexB(sps, pps, idr), joinDelivered())
    }

    @Test
    fun packetsOutOfOrderAndAcrossTheSequenceWrap() {
        val packets = keyFrame(65534, 1)
        val slice = nal(0x41, 50)
        val next = packet((65534 + packets.size) and 0xFFFF, 2, true, slice + footer())
        // The small frame after it comes first, and waits until it's known that it starts there.
        receiver.onPacket(next)
        assertEquals(0L, receiver.decoded)
        var i = packets.size - 1
        while (i >= 0) receiver.onPacket(packets[i--])
        assertEquals(2L, receiver.decoded)
        // The packet it waited for came first, and the engine puts packets in order itself.
        val small = Rtp.parse(delivered[0])!!
        assertArrayEquals(slice, small.payload())
    }

    @Test
    fun missingPacketHoldsTheFrameUntilItComesBack() {
        val packets = keyFrame(10, 1)
        receiver.onPacket(packets[0])
        receiver.onPacket(packets[1])
        receiver.onPacket(packets[3])
        assertEquals(0, delivered.size)
        receiver.onPacket(packets[2])
        assertEquals(1L, receiver.decoded)
    }

    @Test
    fun severalUnitsInOnePacketWithTheFooter() {
        val slice = nal(0x65, 40)
        receiver.onPacket(packet(5, 1, true, stapA(sps, pps, slice + footer())))
        assertArrayEquals(annexB(sps, pps, slice), joinDelivered())
    }

    @Test
    fun undecryptableFramesAreCountedAndDropped() {
        receiver.onPacket(packet(5, 1, true, stapA(sps, pps)))
        assertEquals(1L, receiver.failed)
        assertTrue(delivered.isEmpty())
    }

    private companion object {
        const val FOOTER = 0xFA.toByte()
        const val FOOTER_BYTES = 18
    }
}
