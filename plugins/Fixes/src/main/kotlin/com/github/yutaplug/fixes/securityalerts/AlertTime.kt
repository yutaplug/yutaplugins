package com.github.yutaplug.fixes.securityalerts

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.regex.Pattern

/** ISO 8601 times as Discord writes them. */
internal object AlertTime {
    private val TIME: Pattern =
        Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})[ T](\\d{2}):(\\d{2}):(\\d{2})(?:\\.\\d+)?(Z|[+-]\\d{2}:?\\d{2})?")

    /** "2023-08-15 22:25:33.184657+00:00" (a space, microseconds, an offset), or with a T and Z. Null for others. */
    fun millis(value: String): Long? {
        val match = TIME.matcher(value.trim())
        if (!match.matches()) return null
        fun number(group: Int) = Integer.parseInt(match.group(group)!!)
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        calendar.clear()
        calendar.set(number(1), number(2) - 1, number(3), number(4), number(5), number(6))
        val zone = match.group(7)
        if (zone == null || zone == "Z") return calendar.timeInMillis
        val digits = zone.substring(1).replace(":", "")
        val minutes = Integer.parseInt(digits.substring(0, 2)) * 60 + Integer.parseInt(digits.substring(2, 4))
        return calendar.timeInMillis - (if (zone[0] == '-') -1 else 1) * minutes * 60_000L
    }

    fun write(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(millis))
}
