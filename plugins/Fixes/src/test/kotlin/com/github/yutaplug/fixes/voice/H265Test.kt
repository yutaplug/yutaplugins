package com.github.yutaplug.fixes.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class H265Test {
    private val delivered = ArrayList<ByteArray>()
    private val receiver = IncomingNalVideo(H265, { _, f -> f.copyOf(f.size - FOOTER_BYTES) }, { 0L }) { delivered.add(it) }

    private fun packet(seq: Int, marker: Boolean, payload: ByteArray): Rtp.Parts {
        val p = ByteArray(12 + payload.size)
        p[0] = 0x80.toByte()
        p[1] = ((if (marker) 0x80 else 0) or 124).toByte()
        Bytes.putU16(p, 2, seq)
        System.arraycopy(payload, 0, p, 12, payload.size)
        return Rtp.parse(p)!!
    }

    private fun nal(type: Int, size: Int): ByteArray {
        val out = ByteArray(size)
        out[0] = (type shl 1).toByte()
        out[1] = 1
        var i = 2
        while (i < size) {
            // Zeros in pairs, also at the places frames are cut, but never a start code.
            out[i] = (if (i % 5 < 2) 0 else i % 100 + 4).toByte()
            i++
        }
        out[size - 1] = 0x55
        return out
    }

    private fun aggregate(vararg nals: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(48 shl 1)
        out.write(1)
        for (n in nals) {
            out.write(n.size ushr 8)
            out.write(n.size)
            out.write(n, 0, n.size)
        }
        return out.toByteArray()
    }

    private fun fragments(nal: ByteArray, chunk: Int): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var at = 2
        while (at < nal.size) {
            val size = Math.min(chunk, nal.size - at)
            val p = ByteArray(3 + size)
            p[0] = (49 shl 1).toByte()
            p[1] = nal[1]
            p[2] = ((if (at == 2) 0x80 else 0) or (if (at + size == nal.size) 0x40 else 0) or (nal[0].toInt() ushr 1)).toByte()
            System.arraycopy(nal, at, p, 3, size)
            out.add(p)
            at += size
        }
        return out
    }

    private fun annexB(vararg nals: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (n in nals) {
            out.write(byteArrayOf(0, 0, 0, 1), 0, 4)
            out.write(n, 0, n.size)
        }
        return out.toByteArray()
    }

    /** What the engine hands its H264 decoder: the packets it got, put together as H264. */
    private fun asEngine(): ByteArray {
        val parts = ArrayList<Rtp.Parts>()
        for (p in delivered) parts.add(Rtp.parse(p)!!)
        assertTrue(H264.startsKeyFrame(parts[0]) || parts[0].payload()[0].toInt() == 0x41)
        return H264.join(parts)!!
    }

    @Test
    fun keyFrameComesOutOfItsH264Disguise() {
        val vps = nal(32, 24)
        val sps = nal(33, 40)
        val pps = nal(34, 9)
        val picture = nal(19, 5000)
        val pieces = fragments(picture + ByteArray(FOOTER_BYTES) { 9 }, 1100)
        receiver.onPacket(packet(1, false, aggregate(vps, sps, pps)))
        var i = 0
        while (i < pieces.size) {
            receiver.onPacket(packet(2 + i, i == pieces.size - 1, pieces[i]))
            i++
        }
        assertEquals(1L, receiver.decoded)
        assertEquals(pieces.size + 1, delivered.size)
        i = 0
        while (i < delivered.size) {
            assertEquals(1 + i, Bytes.u16(delivered[i], 2))
            assertTrue("packet of ${delivered[i].size} bytes", delivered[i].size < 1400)
            i++
        }
        assertArrayEquals(annexB(vps, sps, pps, picture), H265.unpack(asEngine()))
    }

    @Test
    fun smallFrameInOnePacket() {
        val key = nal(19, 60)
        receiver.onPacket(packet(1, true, aggregate(nal(32, 9), key + ByteArray(FOOTER_BYTES))))
        delivered.clear()
        val slice = nal(1, 30)
        receiver.onPacket(packet(2, true, slice + ByteArray(FOOTER_BYTES) { 9 }))
        // Same timestamp here, but the marker before it ended that frame.
        assertEquals(2L, receiver.decoded)
        assertArrayEquals(annexB(slice), H265.unpack(asEngine()))
    }

    @Test
    fun realH264IsNotUnpacked() {
        assertNull(H265.unpack(annexB(byteArrayOf(0x67, 1, 2), byteArrayOf(0x65, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66))))
    }

    @Test
    fun sizeComesFromTheSps() {
        val sps = BitWriter()
        sps.bits(33 shl 1, 8)
        sps.bits(1, 8)
        sps.bits(0, 4)
        sps.bits(0, 3)
        sps.bits(1, 1)
        // The general profile and level of a Main 1080p stream, with the 0x03 bytes that keep start codes out.
        for (b in intArrayOf(0x01, 0x60, 0x00, 0x00, 0x03, 0x00, 0x90, 0x00, 0x00, 0x03, 0x00, 0x00, 0x03, 0x00, 0x7B)) sps.bits(b, 8)
        sps.ue(0)
        sps.ue(1)
        sps.ue(1920)
        sps.ue(1088)
        sps.bits(1, 1)
        sps.ue(0)
        sps.ue(0)
        sps.ue(0)
        sps.ue(4)
        assertArrayEquals(intArrayOf(1920, 1080), H265.size(annexB(nal(32, 9), sps.finish())))
    }

    private companion object {
        const val FOOTER_BYTES = 18
    }
}
