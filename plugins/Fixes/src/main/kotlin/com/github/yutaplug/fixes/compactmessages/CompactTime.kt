package com.github.yutaplug.fixes.compactmessages

import android.content.Context
import android.text.TextPaint
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.discord.models.message.Message
import com.github.yutaplug.fixes.ThemeUi
import java.util.Calendar

/** The column at the start of a compact row: only the hour, as on desktop, since the chat has a line for each day. */
internal object CompactTime {
    private const val START_DP = 4

    /** With [START_DP], ends 4dp before Discord's 58dp line where messages start. */
    private const val WIDTH_DP = 50
    private const val SIZE_SP = 11f

    /** The size of the pictures and icons in compact rows, and the gap after them. */
    const val PICTURE_DP = 16
    const val PICTURE_GAP_DP = 4

    /** With a picture in the column too: ends 4dp before it. */
    private const val SHORT_START_DP = 2
    private const val SHORT_WIDTH_DP = 32

    /** How much smaller than normal the time may get to make room for the picture. */
    private const val LEAST_SCALE = 0.85f

    /** Whether the column has room for a picture after [time]: not with a 12-hour clock, or a very large font. */
    fun leavesRoom(time: TextView): Boolean {
        val context = time.context
        val evening = Calendar.getInstance()
        // A time with as many digits as there can be, on either clock.
        evening.set(Calendar.HOUR_OF_DAY, 22)
        evening.set(Calendar.MINUTE, 58)
        val paint = TextPaint(time.paint)
        paint.textSize = normalSize(context)
        val needed = paint.measureText(DateUtils.formatDateTime(context, evening.timeInMillis, DateUtils.FORMAT_SHOW_TIME))
        return needed * LEAST_SCALE <= ThemeUi.dp(context, SHORT_WIDTH_DP) - 1
    }

    /**
     * Moves Discord's own [time] out of where it is into [row], and returns its place there for the caller to finish.
     * [short] leaves the end of the column to a picture.
     */
    fun move(time: TextView, row: ConstraintLayout, short: Boolean): ConstraintLayout.LayoutParams {
        (time.parent as ViewGroup).removeView(time)
        time.gravity = Gravity.END
        time.maxWidth = Integer.MAX_VALUE
        val width = ThemeUi.dp(row.context, if (short) SHORT_WIDTH_DP else WIDTH_DP)
        val params = ConstraintLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
        params.marginStart = ThemeUi.dp(row.context, if (short) SHORT_START_DP else START_DP)
        row.addView(time, params)
        return params
    }

    fun show(time: TextView, message: Message) {
        val context: Context = time.context
        val text = DateUtils.formatDateTime(context, message.timestamp?.g() ?: 0L, DateUtils.FORMAT_SHOW_TIME)
        time.text = text
        // A 12-hour time in a large font is made smaller instead of being cut off.
        val normal = normalSize(context)
        time.setTextSize(TypedValue.COMPLEX_UNIT_PX, normal)
        val room = time.layoutParams.width - 1
        val needed = time.paint.measureText(text)
        if (needed > room) time.setTextSize(TypedValue.COMPLEX_UNIT_PX, normal * room / needed * 0.98f)
    }

    private fun normalSize(context: Context): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, SIZE_SP, context.resources.displayMetrics)
}
