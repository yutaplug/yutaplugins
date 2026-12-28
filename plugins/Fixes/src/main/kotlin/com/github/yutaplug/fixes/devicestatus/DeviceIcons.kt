package com.github.yutaplug.fixes.devicestatus

import android.content.Context
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils

/** The icon of each kind of device in [Devices], loaded once, and the status colors. Holds no views. */
internal class DeviceIcons(private val own: Resources?) {
    private val icons = arrayOfNulls<Drawable>(Devices.KINDS)

    /** Discord's own drawable for [kind], or 0 for the headset, which 126.21 has none for. */
    fun resourceOf(kind: Int): Int {
        val name = when (kind) {
            Devices.COMPUTER -> "ic_monitor_white_24dp"
            Devices.BROWSER -> "ic_globe_24dp"
            Devices.PHONE -> "ic_mobile"
            Devices.XBOX -> "ic_account_xbox_white_24dp"
            Devices.PLAYSTATION -> "ic_account_playstation_white_24dp"
            Devices.CONSOLE -> "ic_controller_24dp"
            else -> return 0
        }
        return Utils.getResId(name, "drawable")
    }

    /** The headset, from Discord's current app: a new one each time, for a view of its own. */
    fun headset(): Drawable? {
        val id = own?.getIdentifier("ic_vr_headset", "drawable", "com.github.yutaplug.fixes") ?: 0
        return if (own == null || id == 0) null else ResourcesCompat.getDrawable(own, id, null)?.mutate()
    }

    /** Shared by every row, so it's only to be drawn, right after giving it its place and color. */
    fun of(context: Context, kind: Int): Drawable? = icons[kind] ?: load(context.applicationContext, kind).also { icons[kind] = it }

    private fun load(context: Context, kind: Int): Drawable? {
        val id = resourceOf(kind)
        return if (id == 0) headset() else ContextCompat.getDrawable(context, id)?.mutate()
    }

    companion object {
        // The colors of 126.21's own status icons (ic_status_online_16dp, _idle_, _dnd_). Shared: they never change.
        private val ONLINE = filterOf(0xFF3BA55C)
        private val IDLE = filterOf(0xFFFAA61A)
        private val DND = filterOf(0xFFED4245)

        fun colorOf(status: Int): ColorFilter = when (status) {
            Devices.IDLE -> IDLE
            Devices.DND -> DND
            else -> ONLINE
        }

        private fun filterOf(color: Long) = PorterDuffColorFilter(color.toInt(), PorterDuff.Mode.SRC_IN)
    }
}

/**
 * Someone's [devices] in a row, each in its status's color, to put after their name. The room before the first one is
 * part of it, so the name's own drawable padding stays as it was.
 */
internal class DeviceRow(
    context: Context,
    icons: DeviceIcons,
    val devices: Int,
    val size: Int,
    private val rightToLeft: Boolean,
) : Drawable() {
    private val drawn = arrayOfNulls<Drawable>(Devices.KINDS)
    private val widths = IntArray(Devices.KINDS)
    private val before = size * 2 / 5
    private val between = size / 6
    private val width: Int

    init {
        var total = 0
        var kind = 0
        while (kind < Devices.KINDS) {
            val icon = if (Devices.statusOn(devices, kind) == Devices.NONE) null else icons.of(context, kind)
            if (icon != null && icon.intrinsicHeight > 0) {
                drawn[kind] = icon
                widths[kind] = Math.max(1, heightOf(icon) * icon.intrinsicWidth / icon.intrinsicHeight)
                total += widths[kind] + if (total == 0) before else between
            }
            kind++
        }
        width = total
        setBounds(0, 0, total, size)
    }

    /** The 24dp icons have some room around them; Discord's narrow phone has none, so it's drawn a bit smaller. */
    private fun heightOf(icon: Drawable) = if (icon.intrinsicWidth < icon.intrinsicHeight) size * 5 / 6 else size

    override fun draw(canvas: Canvas) {
        var left = bounds.left + if (rightToLeft) 0 else before
        var kind = 0
        while (kind < Devices.KINDS) {
            val icon = drawn[kind]
            if (icon != null) {
                val height = heightOf(icon)
                val top = bounds.top + (size - height) / 2
                icon.setBounds(left, top, left + widths[kind], top + height)
                icon.colorFilter = DeviceIcons.colorOf(Devices.statusOn(devices, kind))
                icon.draw(canvas)
                left += widths[kind] + between
            }
            kind++
        }
    }

    override fun getIntrinsicWidth() = width

    override fun getIntrinsicHeight() = size

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
