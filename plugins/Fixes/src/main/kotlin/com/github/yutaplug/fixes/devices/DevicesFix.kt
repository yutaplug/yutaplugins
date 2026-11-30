package com.github.yutaplug.fixes.devices

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.patcher.Hook
import com.discord.widgets.settings.WidgetSettings
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi

/**
 * Devices, like newer Discord: a row in User Settings (after Authorized Apps, where newer Discord has it) that opens
 * the list of devices logged in to your account, to log them out. Which one is this device comes from the gateway.
 */
internal class DevicesFix :
    Fix(
        "Devices",
        "Devices",
        "Adds Devices to User Settings, like newer Discord: see every device logged in to your account and log them out.",
    ) {
    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        GatewayAPI.onEvent("READY", Sessions.SessionEvent::class.java) { event -> event.hash?.let { Sessions.currentHash = it } }
        GatewayAPI.onEvent("AUTH_SESSION_CHANGE", Sessions.SessionEvent::class.java) { event -> event.hash?.let { Sessions.currentHash = it } }

        patcher.patch(
            WidgetSettings::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    addRow(call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Devices to the settings", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        // Aliucord has no way to remove one listener: the ones listening with this fix's payload class are taken out.
        try {
            val list = GatewayAPI::class.java.getMethod("getRegisteredEventListeners").invoke(GatewayAPI) as MutableList<*>
            val type = Class.forName("com.aliucord.api.GatewayAPI\$RegisteredEventListener").getMethod("getType")
            list.removeAll { it != null && type.invoke(it) == Sessions.SessionEvent::class.java }
        } catch (e: Throwable) {
            logger.error("Couldn't remove the gateway listeners", e)
        }
    }

    /** A copy of the Authorized Apps row (Discord's settings row, with its icon tint), right after it. */
    private fun addRow(root: View) {
        if (root.findViewById<View>(rowId) != null) return
        val appsId = Utils.getResId("authorized_apps", "id")
        val apps = root.findViewById<View>(appsId) ?: return
        val container = apps.parent as? ViewGroup ?: return
        val template = LayoutInflater.from(root.context).inflate(Utils.getResId("widget_settings", "layout"), null)
        val row = template.findViewById<TextView>(appsId) ?: return
        (row.parent as ViewGroup).removeView(row)
        row.id = rowId
        row.text = "Devices"
        val icon = ContextCompat.getDrawable(root.context, Utils.getResId("ic_monitor_white_24dp", "drawable"))?.mutate()
        icon?.setTint(ThemeUi.color(root.context, "colorInteractiveNormal", 0xFFB9BBBE.toInt()))
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        row.setOnClickListener { Utils.openPageWithProxy(it.context, DevicesPage()) }
        container.addView(row, container.indexOfChild(apps) + 1)
    }
}
