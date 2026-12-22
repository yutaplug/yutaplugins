package com.github.yutaplug.fixes

import java.io.ByteArrayOutputStream

/**
 * A protobuf message, read only as far as needed to change a few fields of Discord's settings (`PreloadedUserSettings`)
 * and keep every other field, known or not, exactly as it was. Loops only: Discord's stripped Kotlin runtime breaks
 * some range helpers.
 */
internal class ProtoMessage private constructor(private val fields: List<Field>) {
    /** A field: its number, wire type, value bytes, and the whole field as it was written. */
    private class Field(val number: Int, val wireType: Int, val value: ByteArray, val whole: ByteArray)

    /** The message in field [number] (the last one, as protobuf reads repeated fields), or null. */
    fun child(number: Int): ProtoMessage? = last(number, LENGTH)?.let { read(it.value) }

    /** The string in field [number] (UTF-8), or null. */
    fun text(number: Int): String? = last(number, LENGTH)?.let { String(it.value, Charsets.UTF_8) }

    /** The varint in field [number], or null. */
    fun number(number: Int): Long? = last(number, VARINT)?.let { Cursor(it.value).varint() }

    /** Every message in field [number], in order: a repeated field, or a map's entries (key 1, value 2). */
    fun children(number: Int): List<ProtoMessage> {
        val out = ArrayList<ProtoMessage>()
        for (field in fields) if (field.number == number && field.wireType == LENGTH) out.add(read(field.value))
        return out
    }

    /** Every string in field [number], in order (a repeated string field). */
    fun texts(number: Int): List<String> {
        val out = ArrayList<String>()
        for (field in fields) if (field.number == number && field.wireType == LENGTH) out.add(String(field.value, Charsets.UTF_8))
        return out
    }

    /** Every varint in field [number], in order: a repeated number field, packed or not. */
    fun numbers(number: Int): List<Long> {
        val out = ArrayList<Long>()
        for (field in fields) {
            if (field.number != number) continue
            if (field.wireType == VARINT) {
                out.add(Cursor(field.value).varint())
            } else if (field.wireType == LENGTH) {
                val cursor = Cursor(field.value)
                while (cursor.at < field.value.size) out.add(cursor.varint())
            }
        }
        return out
    }

    /** The fixed64 in field [number] (little-endian), or null. */
    fun fixed64(number: Int): Long? = last(number, FIXED64)?.let { littleEndian(it.value, 0) }

    /** Every fixed64 in field [number], in order: a repeated field, packed or not. */
    fun fixed64s(number: Int): List<Long> {
        val out = ArrayList<Long>()
        for (field in fields) {
            if (field.number != number || (field.wireType != FIXED64 && field.wireType != LENGTH)) continue
            var start = 0
            while (start + 8 <= field.value.size) {
                out.add(littleEndian(field.value, start))
                start += 8
            }
        }
        return out
    }

    /** This message with every field [number] taken out and [field] (whole encoded fields) added at the end. */
    fun replacing(number: Int, field: ByteArray): ProtoMessage {
        val kept = ArrayList<Field>()
        for (existing in fields) if (existing.number != number) kept.add(existing)
        kept.addAll(fieldsOf(field))
        return ProtoMessage(kept)
    }

    fun toBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        for (field in fields) out.write(field.whole)
        return out.toByteArray()
    }

    private fun last(number: Int, wireType: Int): Field? {
        var found: Field? = null
        for (field in fields) if (field.number == number && field.wireType == wireType) found = field
        return found
    }

    /** Reads through bytes. */
    private class Cursor(val bytes: ByteArray) {
        var at = 0

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (at >= bytes.size) throw IllegalArgumentException("Protobuf ends inside a number")
                val b = bytes[at++].toInt() and 0xFF
                if (shift >= 63 && b > 1) throw IllegalArgumentException("Protobuf number too long")
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b < 0x80) return result
                shift += 7
            }
        }

        fun skip(count: Long) {
            if (count < 0 || count > bytes.size - at) throw IllegalArgumentException("Protobuf ends inside a field")
            at += count.toInt()
        }
    }

    companion object {
        private const val VARINT = 0
        private const val FIXED64 = 1
        private const val LENGTH = 2
        private const val FIXED32 = 5

        val EMPTY = ProtoMessage(emptyList())

        fun read(bytes: ByteArray): ProtoMessage = ProtoMessage(fieldsOf(bytes))

        /** A whole varint field. */
        fun varint(number: Int, value: Long): ByteArray = join(key(number, VARINT), encode(value))

        /** A whole fixed64 field (little-endian). */
        fun fixed64(number: Int, value: Long): ByteArray {
            val bytes = ByteArray(8)
            var i = 0
            while (i < 8) {
                bytes[i] = (value ushr (8 * i)).toByte()
                i++
            }
            return join(key(number, FIXED64), bytes)
        }

        /** A whole float field (fixed32, little-endian). */
        fun float(number: Int, value: Float): ByteArray {
            val bits = java.lang.Float.floatToIntBits(value)
            val bytes = ByteArray(4)
            var i = 0
            while (i < 4) {
                bytes[i] = (bits ushr (8 * i)).toByte()
                i++
            }
            return join(key(number, FIXED32), bytes)
        }

        /** A whole message (or bytes) field. */
        fun nested(number: Int, body: ByteArray): ByteArray = join(key(number, LENGTH), encode(body.size.toLong()), body)

        /** A whole string field (UTF-8). */
        fun text(number: Int, value: String): ByteArray = nested(number, value.toByteArray(Charsets.UTF_8))

        /** A whole `google.protobuf.BoolValue` field. */
        fun boolWrapper(number: Int, value: Boolean): ByteArray = nested(number, varint(1, if (value) 1L else 0L))

        /** A whole packed repeated varint field (nothing when [values] is empty, as protobuf writes it). */
        fun packed(number: Int, values: List<Long>): ByteArray {
            if (values.isEmpty()) return ByteArray(0)
            val body = ByteArrayOutputStream()
            for (value in values) body.write(encode(value))
            return nested(number, body.toByteArray())
        }

        /** A whole packed repeated fixed64 field (nothing when [values] is empty). */
        fun packedFixed64(number: Int, values: List<Long>): ByteArray {
            if (values.isEmpty()) return ByteArray(0)
            val body = ByteArrayOutputStream()
            for (value in values) {
                var i = 0
                while (i < 8) body.write((value ushr (8 * i++)).toInt())
            }
            return nested(number, body.toByteArray())
        }

        private fun littleEndian(bytes: ByteArray, start: Int): Long {
            var value = 0L
            var i = 7
            while (i >= 0) value = (value shl 8) or (bytes[start + i--].toLong() and 0xFF)
            return value
        }

        private fun fieldsOf(bytes: ByteArray): List<Field> {
            val out = ArrayList<Field>()
            val cursor = Cursor(bytes)
            while (cursor.at < bytes.size) {
                val start = cursor.at
                val key = cursor.varint()
                if (key < 8 || key > 0xFFFFFFFFL) throw IllegalArgumentException("Bad protobuf field key")
                val wireType = (key and 7).toInt()
                val valueStart: Int
                when (wireType) {
                    VARINT -> {
                        valueStart = cursor.at
                        cursor.varint()
                    }
                    FIXED64 -> {
                        valueStart = cursor.at
                        cursor.skip(8)
                    }
                    FIXED32 -> {
                        valueStart = cursor.at
                        cursor.skip(4)
                    }
                    LENGTH -> {
                        val length = cursor.varint()
                        valueStart = cursor.at
                        cursor.skip(length)
                    }
                    else -> throw IllegalArgumentException("Protobuf wire type $wireType isn't supported")
                }
                out.add(Field((key ushr 3).toInt(), wireType, bytes.copyOfRange(valueStart, cursor.at), bytes.copyOfRange(start, cursor.at)))
            }
            return out
        }

        private fun key(number: Int, wireType: Int) = encode((number.toLong() shl 3) or wireType.toLong())

        private fun encode(value: Long): ByteArray {
            val out = ByteArrayOutputStream()
            var left = value
            while (left and 0x7FL.inv() != 0L) {
                out.write(((left and 0x7F) or 0x80).toInt())
                left = left ushr 7
            }
            out.write(left.toInt())
            return out.toByteArray()
        }

        private fun join(vararg parts: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            for (part in parts) out.write(part)
            return out.toByteArray()
        }
    }
}
