package com.github.yutaplug.fixes.devicestatus

import android.content.res.ColorStateList
import android.graphics.ColorFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter

/** The colors of 126.21's own status icons, or a theme's in their place. */
internal object StatusColors {
    private const val ONLINE = 0xFF3BA55C.toInt()
    private const val IDLE = 0xFFFAA61A.toInt()
    private const val DND = 0xFFED4245.toInt()
    private const val STREAMING = 0xFF593695.toInt()

    private val noState = IntArray(0)
    private val filters = HashMap<Int, ColorFilter>()

    /** Whether Themes or Themer may change them. */
    var fromTheme = false

    val streaming get() = themed(STREAMING)

    /** [status] is one of [Devices]' codes. */
    fun of(status: Int): Int = themed(
        when (status) {
            Devices.IDLE -> IDLE
            Devices.DND -> DND
            else -> ONLINE
        },
    )

    /** Both plugins swap a tint's color here when their theme changes one of Discord's colors with that value. */
    private fun themed(color: Int): Int =
        if (fromTheme) ColorStateList.valueOf(color).getColorForState(noState, color) else color

    fun filterOf(color: Int): ColorFilter {
        filters[color]?.let { return it }
        if (filters.size >= 16) filters.clear()
        return PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN).also { filters[color] = it }
    }
}
