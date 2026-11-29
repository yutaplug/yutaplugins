package com.github.yutaplug.fixes.time

import android.content.Context
import com.discord.utilities.textprocessing.node.TimestampNode
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.chatpicker.ChatInputPicker
import com.github.yutaplug.fixes.chatpicker.ChatInputPicker.Row
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern

/**
 * Newer Discord's `@time`: typing `@time` offers timestamps (`<t:…:…>`) to insert, which everyone sees in their own
 * time zone. Alone it offers now; after it can come a time of day (`5pm`, `13:30`, `9.15am`), which offers today's,
 * the next and the last one, or an amount of time (`in 2h`, `3 days ago`, `45 min`).
 *
 * The newer `s` and `S` styles are drawn in messages by the Markdown fix.
 */
internal class TimeMention :
    Fix(
        "Time",
        "@time timestamps",
        "Type @time in the chat box (optionally followed by a time, like @time 5pm) to insert a timestamp " +
            "that shows in everyone's own time zone, like newer Discord.",
    ) {
    private val picker = ChatInputPicker(
        "@time",
        object : ChatInputPicker.Source {
            override val description = "@time [time] · Refer to a time dynamically in the viewer's time zone"

            override fun rows(query: String) = suggest(query.trim())
        },
    )

    override fun start(context: Context) = picker.install(patcher)

    override fun stop(context: Context) = picker.uninstall()

    /** The rows for what follows `@time`, or null when it isn't a time, which closes the picker. */
    private fun suggest(query: String): List<Row>? {
        val now = Calendar.getInstance()
        now.set(Calendar.MILLISECOND, 0)
        if (query.isEmpty()) return formats(now.seconds(), "S", "f", "F", "R")

        val rows = ArrayList<Row>()
        rows.add(Row.Header("Time formats for $query"))
        val moved = after(query, now)
        if (moved != null) {
            rows.addAll(formats(moved.seconds(), "s", "f", "F", "R"))
            return rows
        }
        val clock = clock(query) ?: return null
        val today = now.clone() as Calendar
        today.set(Calendar.HOUR_OF_DAY, clock[0])
        today.set(Calendar.MINUTE, clock[1])
        today.set(Calendar.SECOND, clock[2])
        val next = today.clone() as Calendar
        if (!next.after(now)) next.add(Calendar.DATE, 1)
        val last = today.clone() as Calendar
        if (last.after(now)) last.add(Calendar.DATE, -1)
        rows.addAll(formats(today.seconds(), if (clock[2] == 0) "t" else "T"))
        rows.addAll(formats(next.seconds(), "s", "f", "F", "R"))
        rows.addAll(formats(last.seconds(), "s", "f", "F", "R"))
        return rows
    }

    private fun Calendar.seconds() = timeInMillis / 1000

    /** A row per style, showing how the timestamp will look. */
    private fun formats(seconds: Long, vararg styles: String): List<Row> = styles.map { style ->
        Row.Choice(look(seconds, style), STYLE_NAMES[style], null, "<t:$seconds:$style>")
    }

    /** 126.21 formats its own styles; `s` and `S` came later. */
    private fun look(seconds: Long, style: String): String {
        if (style != "s" && style != "S") {
            return TimestampNode<TimestampNode.RenderContext>(seconds.toString(), style).formatted.toString()
        }
        val time = if (style == "S") DateFormat.MEDIUM else DateFormat.SHORT
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, time).format(Date(seconds * 1000))
    }

    /** A time of day as hour (0 to 23), minute and second, or null. */
    private fun clock(text: String): IntArray? {
        val m = CLOCK.matcher(text)
        if (!m.matches()) return null
        var hour = m.group(1)!!.toInt()
        val minute = m.group(2)?.toInt() ?: 0
        val second = m.group(3)?.toInt() ?: 0
        val half = m.group(4)?.lowercase(Locale.ROOT)
        if (minute >= 60 || second >= 60) return null
        when (half) {
            null -> if (hour >= 24) return null
            else -> {
                if (hour == 0 || hour > 12) return null
                hour = hour % 12 + if (half == "p") 12 else 0
            }
        }
        return intArrayOf(hour, minute, second)
    }

    /** [now] moved by an amount of time: forward (`2h`, `in 2h`) or back (`2h ago`). Null if [text] isn't one. */
    private fun after(text: String, now: Calendar): Calendar? {
        val m = AMOUNT.matcher(text)
        if (!m.matches()) return null
        val forward = m.group(1) != null
        val back = m.group(4) != null
        if (forward && back) return null
        val unit = m.group(3)!!.lowercase(Locale.ROOT)
        val field = UNITS.firstOrNull { unit in it.second }?.first ?: return null
        val count = m.group(2)!!.toInt()
        val moved = now.clone() as Calendar
        moved.add(field, if (back) -count else count)
        return moved
    }

    private companion object {
        val STYLE_NAMES = mapOf(
            "t" to "Short time",
            "T" to "Long time",
            "s" to "Short date and time",
            "S" to "Short date and time",
            "f" to "Long date and time",
            "F" to "Full date and time",
            "R" to "Relative time",
        )

        /** Each calendar field, with the words (and short forms) that name it. */
        val UNITS = listOf(
            Calendar.SECOND to setOf("s", "sec", "secs", "second", "seconds"),
            Calendar.MINUTE to setOf("m", "min", "mins", "minute", "minutes"),
            Calendar.HOUR_OF_DAY to setOf("h", "hr", "hrs", "hour", "hours"),
            Calendar.DATE to setOf("d", "day", "days"),
            Calendar.WEEK_OF_YEAR to setOf("w", "wk", "wks", "week", "weeks"),
            Calendar.MONTH to setOf("mo", "mos", "month", "months"),
            Calendar.YEAR to setOf("y", "yr", "yrs", "year", "years"),
        )

        /** `h`, `h:mm` or `h:mm:ss` (a dot works too), and an optional `am`/`pm` (`a`, `p.m.`, ...). */
        val CLOCK: Pattern = Pattern.compile("(\\d{1,2})(?:[:.](\\d\\d)(?:[:.](\\d\\d))?)?\\s*(?:([ap])\\.?(?:m\\.?)?)?", Pattern.CASE_INSENSITIVE)

        /** `[in] <number> <unit> [ago]`. */
        val AMOUNT: Pattern = Pattern.compile("(in\\s+)?(\\d{1,6})\\s*([a-z]+)(\\s+ago)?", Pattern.CASE_INSENSITIVE)
    }
}
