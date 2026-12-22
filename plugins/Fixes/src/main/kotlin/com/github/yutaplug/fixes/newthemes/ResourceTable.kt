package com.github.yutaplug.fixes.newthemes

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes a compiled resource table (`resources.arsc`) holding only a few entries of the app's own package. Loaded by
 * Android 11's `ResourcesLoader`, an entry there with an id the app already has replaces it, and a new id adds one.
 * Added to the app's own AssetManager on older Android ([LegacyLookTable]), the entries are given [sdkVersion] as their
 * configuration (`-v<sdk>`), which beats the app's own default ones when Android picks the best match.
 * Values are colors (`#AARRGGBB`) or one string, so no files are needed beside the table.
 *
 * The format is the one aapt2 writes (`ResChunk_header` chunks, little-endian): a table chunk, its value string pool,
 * then one package chunk with its type and key string pools and, for each type used, a type spec and one type chunk
 * in one configuration (the default one, or only [sdkVersion]). Loops only: Discord's Kotlin runtime breaks some
 * range helpers.
 */
internal class ResourceTable(
    private val packageId: Int,
    private val packageName: String,
    private val sdkVersion: Int = 0,
) {
    /** A value: [type] is `Res_value`'s data type ([COLOR], [REFERENCE] or [STRING]), [data] the color, resource id or string's index. */
    class Value(val type: Int, val data: Int)

    private class Entry(val index: Int, val key: String, val value: Value?, val bag: List<Pair<Int, Value>>?)

    private val entries = LinkedHashMap<Int, MutableList<Entry>>()
    private val typeNames = HashMap<Int, String>()
    private val minCounts = HashMap<Int, Int>()
    private val strings = ArrayList<String>()

    fun color(argb: Int) = Value(COLOR, argb)

    /** A reference to the app's resource [id], for what's looked up as a resource and not only as a color. */
    fun reference(id: Int) = Value(REFERENCE, id)

    /** A string value, kept in the table's own string pool. */
    fun string(text: String): Value {
        var at = strings.indexOf(text)
        if (at < 0) {
            strings.add(text)
            at = strings.size - 1
        }
        return Value(STRING, at)
    }

    /** Names type [typeId] (`color`, `style`): only the types used need their real name. */
    fun nameType(typeId: Int, name: String) {
        typeNames[typeId] = name
    }

    /**
     * Makes type [typeId] declare at least [count] entries, the ones past its own empty. Android 5 to 8 log a warning
     * on every lookup of an id past a table's count for its type, so a table beside the app's needs the app's count.
     */
    fun reserve(typeId: Int, count: Int) {
        minCounts[typeId] = count
    }

    /** Adds a plain value as resource [id], named [key]. */
    fun put(id: Int, key: String, value: Value) {
        listFor(id).add(Entry(id and 0xFFFF, key, value, null))
    }

    /** Adds a style (a bag of attribute values, no parent) as resource [id]. Attributes are sorted, as aapt2 does. */
    fun putStyle(id: Int, key: String, items: List<Pair<Int, Value>>) {
        val sorted = ArrayList(items)
        sorted.sortWith(Comparator { a, b -> compareUnsigned(a.first, b.first) })
        listFor(id).add(Entry(id and 0xFFFF, key, null, sorted))
    }

    private fun listFor(id: Int): MutableList<Entry> {
        if ((id ushr 24) != packageId) throw IllegalArgumentException("Resource 0x${Integer.toHexString(id)} isn't in package $packageId")
        val type = (id ushr 16) and 0xFF
        return entries[type] ?: ArrayList<Entry>().also { entries[type] = it }
    }

    fun toBytes(): ByteArray {
        val keys = ArrayList<String>()
        for (list in entries.values) for (entry in list) if (!keys.contains(entry.key)) keys.add(entry.key)

        var lastType = 0
        for (type in entries.keys) if (type > lastType) lastType = type
        val names = ArrayList<String>()
        var t = 1
        while (t <= lastType) {
            names.add(typeNames[t] ?: "unused$t")
            t++
        }

        val body = ByteArrayOutputStream()
        val typeOrder = ArrayList(entries.keys)
        typeOrder.sort()
        for (type in typeOrder) {
            val list = entries[type]!!
            var count = minCounts[type] ?: 0
            for (entry in list) if (entry.index + 1 > count) count = entry.index + 1
            body.write(typeSpec(type, count))
            body.write(typeChunk(type, count, list, keys))
        }

        val typePool = stringPool(names)
        val keyPool = stringPool(keys)
        val packageHeader = 288
        val packageSize = packageHeader + typePool.size + keyPool.size + body.size()
        val pkg = buffer(packageHeader)
        pkg.putShort(PACKAGE_CHUNK).putShort(packageHeader.toShort()).putInt(packageSize)
        pkg.putInt(packageId)
        var c = 0
        while (c < 128) {
            pkg.putChar(if (c < packageName.length) packageName[c] else '\u0000')
            c++
        }
        pkg.putInt(packageHeader) // type strings
        pkg.putInt(0) // last public type
        pkg.putInt(packageHeader + typePool.size) // key strings
        pkg.putInt(0) // last public key
        pkg.putInt(0) // type id offset

        val values = stringPool(strings)
        val tableHeader = 12
        val total = tableHeader + values.size + packageSize
        val out = ByteArrayOutputStream()
        out.write(buffer(tableHeader).putShort(TABLE_CHUNK).putShort(tableHeader.toShort()).putInt(total).putInt(1).array())
        out.write(values)
        out.write(pkg.array())
        out.write(typePool)
        out.write(keyPool)
        out.write(body.toByteArray())
        return out.toByteArray()
    }

    private fun typeSpec(type: Int, count: Int): ByteArray {
        val header = 16
        val spec = buffer(header + 4 * count)
        spec.putShort(TYPE_SPEC_CHUNK).putShort(header.toShort()).putInt(header + 4 * count)
        spec.put(type.toByte()).put(0).putShort(0).putInt(count)
        // Change flags of each entry: none, since every value is the same in every configuration.
        return spec.array()
    }

    private fun typeChunk(type: Int, count: Int, list: List<Entry>, keys: List<String>): ByteArray {
        val data = ByteArrayOutputStream()
        val offsets = IntArray(count)
        var i = 0
        while (i < count) offsets[i++] = NO_ENTRY
        for (entry in list) {
            offsets[entry.index] = data.size()
            val key = keys.indexOf(entry.key)
            val bag = entry.bag
            if (bag == null) {
                val simple = buffer(16)
                simple.putShort(8).putShort(0).putInt(key)
                value(simple, entry.value!!)
                data.write(simple.array())
            } else {
                val map = buffer(16 + 12 * bag.size)
                map.putShort(16).putShort(FLAG_COMPLEX).putInt(key).putInt(0).putInt(bag.size)
                for (item in bag) {
                    map.putInt(item.first)
                    value(map, item.second)
                }
                data.write(map.array())
            }
        }
        val header = 20 + CONFIG_SIZE
        val entriesStart = header + 4 * count
        val chunk = buffer(entriesStart)
        chunk.putShort(TYPE_CHUNK).putShort(header.toShort()).putInt(entriesStart + data.size())
        chunk.put(type.toByte()).put(0).putShort(0).putInt(count).putInt(entriesStart)
        // ResTable_config: its size, then every field 0 (the default configuration) but the SDK version, 24 bytes in.
        chunk.putInt(CONFIG_SIZE)
        if (sdkVersion != 0) chunk.putShort(20 + 24, sdkVersion.toShort())
        chunk.position(header)
        for (offset in offsets) chunk.putInt(offset)
        val out = ByteArrayOutputStream()
        out.write(chunk.array())
        out.write(data.toByteArray())
        return out.toByteArray()
    }

    private fun value(into: ByteBuffer, value: Value) {
        into.putShort(8).put(0).put(value.type.toByte()).putInt(value.data)
    }

    /** A UTF-8 string pool: header, an offset per string, then each string as char count, byte count, bytes, 0. */
    private fun stringPool(items: List<String>): ByteArray {
        val data = ByteArrayOutputStream()
        val offsets = IntArray(items.size)
        var i = 0
        while (i < items.size) {
            offsets[i] = data.size()
            val bytes = items[i].toByteArray(Charsets.UTF_8)
            length(data, items[i].length)
            length(data, bytes.size)
            data.write(bytes)
            data.write(0)
            i++
        }
        while (data.size() % 4 != 0) data.write(0)
        val header = 28
        val start = if (items.isEmpty()) 0 else header + 4 * items.size
        val size = header + 4 * items.size + data.size()
        val pool = buffer(header + 4 * items.size)
        pool.putShort(STRING_POOL_CHUNK).putShort(header.toShort()).putInt(size)
        pool.putInt(items.size).putInt(0).putInt(UTF8_FLAG).putInt(start).putInt(0)
        for (offset in offsets) pool.putInt(offset)
        val out = ByteArrayOutputStream()
        out.write(pool.array())
        out.write(data.toByteArray())
        return out.toByteArray()
    }

    /** A string pool length: one byte below 0x80, else two with the high bit set on the first. */
    private fun length(into: ByteArrayOutputStream, value: Int) {
        if (value < 0x80) {
            into.write(value)
        } else {
            into.write(0x80 or ((value shr 8) and 0x7F))
            into.write(value and 0xFF)
        }
    }

    private fun buffer(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    private fun compareUnsigned(a: Int, b: Int): Int = (a.toLong() and 0xFFFFFFFFL).compareTo(b.toLong() and 0xFFFFFFFFL)

    companion object {
        const val COLOR = 0x1c // TYPE_INT_COLOR_ARGB8
        const val REFERENCE = 0x01
        const val STRING = 0x03

        private const val TABLE_CHUNK: Short = 0x0002
        private const val STRING_POOL_CHUNK: Short = 0x0001
        private const val PACKAGE_CHUNK: Short = 0x0200
        private const val TYPE_CHUNK: Short = 0x0201
        private const val TYPE_SPEC_CHUNK: Short = 0x0202
        private const val FLAG_COMPLEX: Short = 0x0001
        private const val UTF8_FLAG = 1 shl 8
        private const val NO_ENTRY = -1
        private const val CONFIG_SIZE = 64
    }
}
