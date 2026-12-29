package com.github.yutaplug.fixes.dmlist

import com.aliucord.Logger
import com.aliucord.PluginManager
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.Hook
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import java.lang.ref.WeakReference
import java.lang.reflect.Field

/**
 * The MessageRequests plugin (0.0.17) remembers the screen that last showed the DMs, and fills its list with those DMs
 * again each time the app connects. The servers' channels use the same list, so with a server open its channels turned
 * into the DMs for a moment, and a tap in that moment opened a DM (website suggestion 210).
 *
 * Here the plugin forgets that screen once a server is shown. It remembers it again by itself when the DMs are.
 */
internal object MessageRequestsList {
    private const val PLUGIN = "MessageRequests"

    private val logger = Logger("Fixes/MessageRequestsList")

    /** The plugin's `tab`, of the class it was looked up in: updating the plugin loads a new one. */
    private var screen: Field? = null

    /** The class without that field, so it's only looked for once. */
    private var unknown: Class<*>? = null

    fun patch(patcher: PatcherAPI) {
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            Hook { call -> if ((call.args[0] as WidgetChannelListModel).isGuildSelected) forgetScreen() },
        )
    }

    private fun forgetScreen() {
        val plugin = PluginManager.plugins[PLUGIN] ?: return
        val type = plugin.javaClass
        if (type === unknown) return
        try {
            val field = screen?.takeIf { it.declaringClass === type }
                ?: type.getDeclaredField("tab").apply { isAccessible = true }.also { screen = it }
            if ((field.get(plugin) as WeakReference<*>).get() != null) field.set(plugin, WeakReference<WidgetChannelsList>(null))
        } catch (e: Throwable) {
            unknown = type
            logger.error("Couldn't keep $PLUGIN from showing the DMs in a server", e)
        }
    }
}
