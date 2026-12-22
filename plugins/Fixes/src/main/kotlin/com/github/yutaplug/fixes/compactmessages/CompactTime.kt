package com.github.yutaplug.fixes.compactmessages

import android.content.Context
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.discord.models.message.Message
import com.github.yutaplug.fixes.ThemeUi

/** The column at the start of a compact row: only the hour, as on desktop, since the chat has a line for each day. */
internal object CompactTime {
    private const val START_DP = 4

    /** With [START_DP], ends 4dp before Discord's 58dp line where messages start. */
    private const val WIDTH_DP = 50
    private const val SIZE_SP = 11f

    /** Moves Discord's own [time] out of where it is into [row], and returns its place there for the caller to finish. */
    fun move(time: TextView, row: ConstraintLayout): ConstraintLayout.LayoutParams {
        (time.parent as ViewGroup).removeView(time)
        time.gravity = Gravity.END
        time.maxWidth = Integer.MAX_VALUE
        val params = ConstraintLayout.LayoutParams(ThemeUi.dp(row.context, WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT)
        params.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
        params.marginStart = ThemeUi.dp(row.context, START_DP)
        row.addView(time, params)
        return params
    }

    fun show(time: TextView, message: Message) {
        val context: Context = time.context
        val text = DateUtils.formatDateTime(context, message.timestamp?.g() ?: 0L, DateUtils.FORMAT_SHOW_TIME)
        time.text = text
        // A 12-hour time in a large font is made smaller instead of being cut off.
        val metrics = context.resources.displayMetrics
        val normal = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, SIZE_SP, metrics)
        time.setTextSize(TypedValue.COMPLEX_UNIT_PX, normal)
        val room = ThemeUi.dp(context, WIDTH_DP) - 1
        val needed = time.paint.measureText(text)
        if (needed > room) time.setTextSize(TypedValue.COMPLEX_UNIT_PX, normal * room / needed * 0.98f)
    }
}
