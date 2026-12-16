package com.github.yutaplug.fixes.profilestyles

import org.brotli.dec.BrotliInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Unpacks a woff2 font into the plain font file Android reads: the same tables, packed together with Brotli behind a
 * shorter header (W3C's WOFF 2.0). Only fonts whose tables are stored as they are, which those with PostScript
 * outlines (`CFF `) are. TrueType outlines are usually rewritten on top of that, and refused here.
 */
internal object Woff2 {
    private class Table(val tag: String, val length: Int) {
        var offset = 0
    }

    fun unpack(file: ByteArray): ByteArray {
        val header = ByteBuffer.wrap(file)
        if (file.size < HEADER_SIZE || header.getInt(0) != SIGNATURE) throw IOException("Not a woff2 font")
        val flavor = header.getInt(4)
        if (flavor == COLLECTION) throw IOException("A font collection")
        val count = header.getShort(12).toInt() and 0xffff
        val packedSize = header.getInt(20)

        header.position(HEADER_SIZE)
        val tables = ArrayList<Table>(count)
        var size = 0
        while (tables.size < count) {
            val flags = header.get().toInt()
            val known = flags and 0x3f
            val tag = if (known == 0x3f) {
                String(ByteArray(4).also { header.get(it) }, Charsets.ISO_8859_1)
            } else {
                TAGS.substring(known * 4, known * 4 + 4)
            }
            val length = number(header)
            // 0 means unchanged, except for these two, where that's 3.
            val unchanged = if (tag == "glyf" || tag == "loca") 3 else 0
            if ((flags shr 6) and 3 != unchanged) throw IOException("The $tag table is rewritten")
            size += length
            if (length < 0 || size < 0 || size > MAX_SIZE) throw IOException("Bad table sizes")
            tables.add(Table(tag, length).also { it.offset = size - length })
        }

        val data = ByteArray(size)
        BrotliInputStream(ByteArrayInputStream(file, header.position(), packedSize)).use { packed ->
            var done = 0
            while (done < size) {
                val read = packed.read(data, done, size - done)
                if (read <= 0) throw IOException("The font ends early")
                done += read
            }
        }
        return plainFont(flavor, tables.sortedBy { it.tag }, data)
    }

    private fun plainFont(flavor: Int, tables: List<Table>, data: ByteArray): ByteArray {
        val bytes = ByteArrayOutputStream(data.size + 16 * tables.size + 64)
        val out = DataOutputStream(bytes)
        // The biggest power of two that fits in the number of tables, for looking them up.
        val power = 31 - Integer.numberOfLeadingZeros(Math.max(tables.size, 1))
        val range = 16 shl power
        out.writeInt(flavor)
        out.writeShort(tables.size)
        out.writeShort(range)
        out.writeShort(power)
        out.writeShort(tables.size * 16 - range)
        var offset = 12 + 16 * tables.size
        for (table in tables) {
            out.write(table.tag.toByteArray(Charsets.ISO_8859_1))
            out.writeInt(checksum(data, table))
            out.writeInt(offset)
            out.writeInt(table.length)
            offset += padded(table.length)
        }
        for (table in tables) {
            out.write(data, table.offset, table.length)
            var filler = padded(table.length) - table.length
            while (filler-- > 0) out.write(0)
        }
        return bytes.toByteArray()
    }

    private fun padded(length: Int) = (length + 3) and 3.inv()

    /** The table's 32-bit numbers added up, as if it ended in zeros. */
    private fun checksum(data: ByteArray, table: Table): Int {
        var sum = 0
        var i = 0
        while (i < table.length) {
            sum += (data[table.offset + i].toInt() and 0xff) shl (24 - 8 * (i and 3))
            i++
        }
        return sum
    }

    /** A number in groups of seven bits (`UIntBase128`). */
    private fun number(from: ByteBuffer): Int {
        var value = 0
        var left = 5
        while (left-- > 0) {
            val byte = from.get().toInt()
            value = (value shl 7) or (byte and 0x7f)
            if (byte and 0x80 == 0) return value
        }
        throw IOException("Bad number")
    }

    private const val HEADER_SIZE = 48
    private const val SIGNATURE = 0x774F4632 // wOF2
    private const val COLLECTION = 0x74746366 // ttcf
    private const val MAX_SIZE = 8 * 1024 * 1024

    /** The tags woff2 writes as a number, in its order. */
    private const val TAGS =
        "cmapheadhheahmtxmaxpnameOS/2postcvt fpgmglyflocaprepCFF VORGEBDT" +
            "EBLCgasphdmxkernLTSHPCLTVDMXvheavmtxBASEGDEFGPOSGSUBEBSCJSTFMATH" +
            "CBDTCBLCCOLRCPALSVG sbixacntavarbdatblocbslncvarfdscfeatfmtxfvar" +
            "gvarhstyjustlcarmortmorxopbdproptrakZapfSilfGlatGlocFeatSill"
}
