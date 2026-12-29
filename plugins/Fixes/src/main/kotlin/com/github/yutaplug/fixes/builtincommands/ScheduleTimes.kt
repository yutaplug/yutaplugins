package com.github.yutaplug.fixes.builtincommands

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import com.aliucord.Utils
import com.discord.utilities.time.ClockFactory
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** When a message can be scheduled for, by newer Discord's rules: from 10 minutes to 8 days from now. */
internal object ScheduleTimes {
    private const val SOONEST_MS = 10L * 60 * 1000
    private const val LATEST_MS = 8L * 24 * 60 * 60 * 1000

    private fun now(): Long = ClockFactory.get().currentTimeMillis()

    fun iso(time: Long): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date(time))
    }

    fun describe(time: Long): String = DateUtils.formatDateTime(
        Utils.appContext,
        time,
        DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY,
    )

    /** Asks for a day and a time, starting at [current] or the next full hour, until one that's allowed is picked. */
    fun pick(context: Context, current: Long?, picked: (Long) -> Unit) {
        val start = Calendar.getInstance()
        start.timeInMillis = current ?: nextHour()
        askDay(context, start, picked)
    }

    private fun nextHour(): Long {
        val hour = Calendar.getInstance().apply {
            timeInMillis = now()
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.HOUR_OF_DAY, 1)
        }
        if (hour.timeInMillis < now() + SOONEST_MS) hour.add(Calendar.HOUR_OF_DAY, 1)
        return hour.timeInMillis
    }

    private fun askDay(context: Context, start: Calendar, picked: (Long) -> Unit) {
        val dialog = DatePickerDialog(
            context,
            { _, year, month, day ->
                start.set(year, month, day)
                askTime(context, start, picked)
            },
            start.get(Calendar.YEAR),
            start.get(Calendar.MONTH),
            start.get(Calendar.DAY_OF_MONTH),
        )
        dialog.datePicker.minDate = now()
        dialog.datePicker.maxDate = now() + LATEST_MS
        dialog.show()
    }

    private fun askTime(context: Context, start: Calendar, picked: (Long) -> Unit) {
        TimePickerDialog(
            context,
            { _, hour, minute ->
                start.set(Calendar.HOUR_OF_DAY, hour)
                start.set(Calendar.MINUTE, minute)
                start.set(Calendar.SECOND, 0)
                start.set(Calendar.MILLISECOND, 0)
                val time = start.timeInMillis
                when {
                    time < now() + SOONEST_MS -> {
                        Utils.showToast("Pick a time at least 10 minutes from now")
                        askTime(context, start, picked)
                    }
                    time > now() + LATEST_MS -> {
                        Utils.showToast("Pick a time in the next 8 days")
                        askDay(context, start, picked)
                    }
                    else -> picked(time)
                }
            },
            start.get(Calendar.HOUR_OF_DAY),
            start.get(Calendar.MINUTE),
            DateFormat.is24HourFormat(context),
        ).show()
    }
}
