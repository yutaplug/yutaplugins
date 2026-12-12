package com.github.yutaplug.fixes.devicestatus

import android.content.Context
import android.content.res.ColorStateList
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.presence.ClientStatus
import com.discord.models.presence.Presence
import com.discord.utilities.presence.PresenceUtils
import com.discord.views.StatusView
import com.github.yutaplug.fixes.Fix
import java.util.WeakHashMap

/**
 * Status dots that show the device someone is on: a phone, a computer or a globe (the browser), in their status's
 * color. 126.21 already swaps the dot for a green phone, but only for someone online on their phone alone.
 *
 * Every status dot in the app is a [StatusView], filled by `setPresence` (chat, member list, DMs, friends, profiles,
 * the title bar), so there's one hook. A presence lists each device's own status (`client_status`: `desktop`,
 * `mobile`, `web`; docs.discord.food, Presence); the icon is the device whose status is the one shown, preferring
 * the computer, then the browser, then the phone. Streaming, offline and invisible keep Discord's own icons.
 */
internal class DeviceStatusFix :
    Fix(
        "BetterStatusIndicators",
        "Device status",
        "Shows the device someone is on (phone, computer or browser) in their status's color, instead of the dot.",
    ) {
    private val phone by lazy { Utils.getResId("ic_mobile", "drawable") }
    private val computer by lazy { Utils.getResId("ic_monitor_white_24dp", "drawable") }
    private val browser by lazy { Utils.getResId("ic_globe_24dp", "drawable") }

    /** Dots this tinted, to clear when the fix stops. Weak: views come and go with their screens. */
    private val tinted = WeakHashMap<StatusView, Boolean>()

    override fun start(context: Context) {
        patcher.patch(
            StatusView::class.java.getDeclaredMethod("setPresence", Presence::class.java),
            Hook { call -> show(call.thisObject as StatusView, call.args[0] as Presence?) },
        )
    }

    override fun stop(context: Context) {
        // Their next setPresence redraws Discord's own icon, but nothing would take the tint away again.
        for (view in ArrayList(tinted.keys)) {
            view.imageTintList = null
            view.invalidate()
        }
        tinted.clear()
    }

    private fun show(view: StatusView, presence: Presence?) {
        val device = if (view.l && presence != null) deviceOf(presence) else null
        if (device == null) {
            // Rows are reused: a tint left from someone else's icon would color Discord's own dot.
            if (view.imageTintList != null) {
                view.imageTintList = null
                tinted.remove(view)
            }
            return
        }
        val icon = when (device.kind) {
            PHONE -> phone
            COMPUTER -> computer
            else -> browser
        }
        if (icon == 0) return
        view.setImageResource(icon)
        view.imageTintList = ColorStateList.valueOf(colorOf(device.status))
        tinted[view] = true
        // Discord's background behind the icon: a circle for round icons, a rounded square like its phone's.
        view.m = device.kind == BROWSER
        view.invalidate()
    }

    private class Device(val kind: Int, val status: ClientStatus)

    private fun deviceOf(presence: Presence): Device? {
        val shown = presence.status ?: return null
        if (shown != ClientStatus.ONLINE && shown != ClientStatus.IDLE && shown != ClientStatus.DND) return null
        if (PresenceUtils.INSTANCE.getStreamingActivity(presence) != null) return null
        val devices = presence.clientStatuses ?: return null
        // ClientStatuses' getters: a() desktop, b() mobile, c() web (OFFLINE when the device isn't on).
        val computer = devices.a()
        val phone = devices.b()
        val browser = devices.c()
        return when {
            computer == shown -> Device(COMPUTER, shown)
            browser == shown -> Device(BROWSER, shown)
            phone == shown -> Device(PHONE, shown)
            computer != ClientStatus.OFFLINE -> Device(COMPUTER, shown)
            browser != ClientStatus.OFFLINE -> Device(BROWSER, shown)
            phone != ClientStatus.OFFLINE -> Device(PHONE, shown)
            else -> null
        }
    }

    /** The colors of 126.21's own status icons (`ic_status_online_16dp`, `_idle_`, `_dnd_`). */
    private fun colorOf(status: ClientStatus) = when (status) {
        ClientStatus.IDLE -> IDLE
        ClientStatus.DND -> DND
        else -> ONLINE
    }

    private companion object {
        const val PHONE = 0
        const val COMPUTER = 1
        const val BROWSER = 2

        val ONLINE = 0xFF3BA55C.toInt()
        val IDLE = 0xFFFAA61A.toInt()
        val DND = 0xFFED4245.toInt()
    }
}
