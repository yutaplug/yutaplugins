package com.github.yutaplug.fixes.viewraw

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import com.discord.api.utcdatetime.UtcDateTime
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.IdentityHashMap
import java.util.Locale
import java.util.TimeZone

/**
 * Writes one of the app's objects (a message, with its author, embeds, reactions...) as indented JSON with Discord's
 * API names: each field, snake_case, keys sorted, times as ISO 8601. It reads the objects' fields itself, so it shows
 * what the app holds, including fields 126.21 parses but never uses.
 */
internal class RawJson(private val colors: Colors) {
    /** Colors of the parts, as Discord's code blocks color code. */
    class Colors(val key: Int, val string: Int, val keyword: Int)

    val text = SpannableStringBuilder()

    /** Objects being written, to write a reference back to one of them as a note instead of looping forever. */
    private val open = IdentityHashMap<Any, Boolean>()

    fun write(value: Any?): RawJson {
        value(value, 0)
        return this
    }

    private fun value(value: Any?, depth: Int) {
        if (text.length > MAX_CHARS) return
        when (value) {
            null -> colored("null", colors.keyword)
            is Boolean -> colored(value.toString(), colors.keyword)
            is Number -> text.append(value.toString())
            is CharSequence -> quoted(value.toString(), colors.string)
            is Char -> quoted(value.toString(), colors.string)
            is Enum<*> -> quoted(value.name, colors.string)
            is UtcDateTime -> quoted(isoTime(value.g()), colors.string)
            is Collection<*> -> list(value.iterator(), value.isEmpty(), depth)
            is Array<*> -> list(value.iterator(), value.isEmpty(), depth)
            is Map<*, *> -> map(value, depth)
            else -> obj(value, depth)
        }
    }

    private fun list(items: Iterator<*>, empty: Boolean, depth: Int) {
        if (empty) {
            text.append("[]")
            return
        }
        text.append('[')
        var first = true
        while (items.hasNext()) {
            if (!first) text.append(',')
            first = false
            newline(depth + 1)
            value(items.next(), depth + 1)
        }
        newline(depth)
        text.append(']')
    }

    private fun map(entries: Map<*, *>, depth: Int) {
        val sorted = ArrayList<Pair<String, Any?>>(entries.size)
        for ((k, v) in entries) sorted.add(Pair(k.toString(), v))
        sorted.sortWith(compareBy { it.first })
        members(sorted, depth)
    }

    private fun obj(value: Any, depth: Int) {
        if (depth > MAX_DEPTH || open.containsKey(value)) {
            quoted("…", colors.string)
            return
        }
        open[value] = true
        try {
            val fields = fieldsOf(value.javaClass)
            val members = ArrayList<Pair<String, Any?>>(fields.size)
            for (field in fields) {
                val content = try {
                    field.second.get(value)
                } catch (_: Throwable) {
                    continue
                }
                members.add(Pair(field.first, content))
            }
            members(members, depth)
        } finally {
            open.remove(value)
        }
    }

    private fun members(members: List<Pair<String, Any?>>, depth: Int) {
        if (members.isEmpty()) {
            text.append("{}")
            return
        }
        text.append('{')
        var first = true
        for ((name, content) in members) {
            if (!first) text.append(',')
            first = false
            newline(depth + 1)
            quoted(name, colors.key)
            text.append(": ")
            value(content, depth + 1)
        }
        newline(depth)
        text.append('}')
    }

    private fun newline(depth: Int) {
        text.append('\n')
        var i = 0
        while (i < depth) {
            text.append("  ")
            i++
        }
    }

    private fun colored(part: String, color: Int) {
        val start = text.length
        text.append(part)
        text.setSpan(ForegroundColorSpan(color), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun quoted(raw: String, color: Int) {
        val out = StringBuilder(raw.length + 2)
        out.append('"')
        for (c in raw) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (c < ' ') out.append(String.format(Locale.ROOT, "\\u%04x", c.code)) else out.append(c)
            }
        }
        out.append('"')
        colored(out.toString(), color)
    }

    companion object {
        /** Past this, the rest is left out: a huge message (many embeds) shouldn't freeze the page. */
        private const val MAX_CHARS = 300_000
        private const val MAX_DEPTH = 12

        /** State the app keeps for sending and drawing a message, which isn't part of the message itself. */
        private val LOCAL_FIELDS = setOf(
            "cachedReactionsMap", "captchaPayload", "hasLocalUploads", "hit", "initialAttemptTimestamp",
            "lastManualAttemptTimestamp", "localAttachments", "numRetries",
        )

        /** Each class's (JSON name, field) pairs, sorted by name. Bounded by the number of model classes. */
        private val fieldCache = HashMap<Class<*>, List<Pair<String, Field>>>()

        fun forget() {
            synchronized(fieldCache) { fieldCache.clear() }
        }

        private fun fieldsOf(type: Class<*>): List<Pair<String, Field>> {
            synchronized(fieldCache) { fieldCache[type]?.let { return it } }
            val found = ArrayList<Pair<String, Field>>()
            val seen = HashSet<String>()
            var current: Class<*>? = type
            while (current != null && current != Any::class.java) {
                for (field in current.declaredFields) {
                    val mods = field.modifiers
                    if (Modifier.isStatic(mods) || Modifier.isTransient(mods) || field.isSynthetic) continue
                    if (field.name in LOCAL_FIELDS || field.name.startsWith("$")) continue
                    val name = snakeCase(field.name)
                    if (!seen.add(name)) continue
                    try {
                        field.isAccessible = true
                    } catch (_: Throwable) {
                        continue
                    }
                    found.add(Pair(name, field))
                }
                current = current.superclass
            }
            found.sortWith(compareBy { it.first })
            synchronized(fieldCache) {
                if (fieldCache.size > 256) fieldCache.clear()
                fieldCache[type] = found
            }
            return found
        }

        private fun snakeCase(name: String): String {
            val out = StringBuilder(name.length + 4)
            for (c in name) {
                if (Character.isUpperCase(c)) {
                    if (out.isNotEmpty()) out.append('_')
                    out.append(Character.toLowerCase(c))
                } else {
                    out.append(c)
                }
            }
            return out.toString()
        }

        private fun isoTime(millis: Long): String {
            val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'+00:00'", Locale.ROOT)
            format.timeZone = TimeZone.getTimeZone("UTC")
            return format.format(Date(millis))
        }
    }
}
